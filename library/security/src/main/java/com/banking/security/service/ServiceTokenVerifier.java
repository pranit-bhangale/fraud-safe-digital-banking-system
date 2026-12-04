package com.banking.security.service;

import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stateless, dependency-free RS256 verifier for internal service-to-service JWTs.
 * Validates cryptographic signature against the classpath RSA public key, expiry,
 * token type ({@code service}), and {@code ROLE_INTERNAL_SERVICE}.
 *
 * @param publicKey Returns the underlying RSA public key used for signature validation.
 */
@Slf4j
public record ServiceTokenVerifier(RSAPublicKey publicKey) {

    private static final long ALLOWED_CLOCK_SKEW_SECONDS = 30L;

    /**
     * Strips an optional {@code Bearer } prefix from an HTTP or gRPC metadata header value.
     *
     * @param headerValue raw header value
     * @return stripped JWT string, or {@code null} if blank/missing
     */
    public static String extractBearerToken(final String headerValue) {
        if (headerValue == null || headerValue.isBlank()) return null;
        final String trimmed = headerValue.strip();
        if (trimmed.regionMatches(true, 0, "Bearer", 0, 6)) {
            final String token = trimmed.substring(6).strip();
            return token.isBlank() ? null : token;
        }
        return trimmed;
    }

    private static String decodeUrlString(final String base64Url) {
        return new String(Base64.getUrlDecoder().decode(base64Url), StandardCharsets.UTF_8);
    }

    private static Long asLong(final Object value) {
        return value instanceof Number num ? num.longValue() : null;
    }

    private static String firstNonBlankString(final Object primary, final Object fallback) {
        if (primary instanceof String s && !s.isBlank()) return s;
        if (fallback instanceof String s && !s.isBlank()) return s;
        return null;
    }

    private static List<String> asStringList(final Object value) {
        if (!(value instanceof List<?> rawList)) return List.of();
        final List<String> result = new ArrayList<>(rawList.size());
        for (final Object item : rawList) {
            if (item instanceof String s && !s.isBlank()) result.add(s);
        }
        return List.copyOf(result);
    }

    /**
     * Minimal RFC-8259 JSON object parser for standard flat JWT headers and claim sets
     * containing strings, numbers, booleans, null, and string arrays.
     */
    private static Map<String, Object> parseFlatJsonObject(final String json) {
        final JsonCursor cursor = new JsonCursor(json);
        cursor.skipWhitespace();
        cursor.expect('{');
        final Map<String, Object> result = new LinkedHashMap<>();
        cursor.skipWhitespace();
        if (cursor.peek('}')) {
            cursor.advance();
            return result;
        }
        while (true) {
            cursor.skipWhitespace();
            final String key = cursor.readString();
            cursor.skipWhitespace();
            cursor.expect(':');
            cursor.skipWhitespace();
            final Object value = cursor.readValue();
            result.put(key, value);
            cursor.skipWhitespace();
            if (cursor.peek(',')) {
                cursor.advance();
                continue;
            }
            if (cursor.peek('}')) {
                cursor.advance();
                cursor.skipWhitespace();
                if (!cursor.isAtEnd()) {
                    throw new IllegalArgumentException("Unexpected trailing characters in JWT JSON");
                }
                return result;
            }
            throw new IllegalArgumentException("Malformed JSON object in JWT");
        }
    }

    /**
     * Verifies a raw token or {@code Bearer <token>} header value.
     *
     * @param tokenOrHeader raw compact JWT or Bearer header value
     * @return parsed {@link ServicePrincipal} when valid, otherwise {@link Optional#empty()}
     */
    public Optional<ServicePrincipal> verify(final String tokenOrHeader) {
        final String token = extractBearerToken(tokenOrHeader);
        if (token == null) return Optional.empty();
        final int firstDot = token.indexOf('.');
        final int lastDot = token.lastIndexOf('.');
        if (firstDot <= 0 || lastDot <= firstDot + 1 || lastDot >= token.length() - 1) return Optional.empty();
        if (token.indexOf('.', firstDot + 1) != lastDot) return Optional.empty();
        final String headerPart = token.substring(0, firstDot);
        final String payloadPart = token.substring(firstDot + 1, lastDot);
        final String signaturePart = token.substring(lastDot + 1);
        final String signingInput = headerPart + "." + payloadPart;
        try {
            final Map<String, Object> header = parseFlatJsonObject(decodeUrlString(headerPart));
            if (!"RS256".equals(header.get("alg"))) {
                log.debug("[ServiceTokenVerifier:Reject] reason=unsupported_alg, alg={}", header.get("alg"));
                return Optional.empty();
            }
            final byte[] signatureBytes = Base64.getUrlDecoder().decode(signaturePart);
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(publicKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(signatureBytes)) {
                log.debug("[ServiceTokenVerifier:Reject] reason=invalid_signature");
                return Optional.empty();
            }
            final Map<String, Object> claims = parseFlatJsonObject(decodeUrlString(payloadPart));
            final Object typeObj = claims.get(ServiceTokenConstants.TOKEN_TYPE_CLAIM);
            if (!ServiceTokenConstants.SERVICE_TOKEN_TYPE.equals(typeObj)) {
                log.debug("[ServiceTokenVerifier:Reject] reason=invalid_token_type, type={}", typeObj);
                return Optional.empty();
            }
            final long now = Instant.now().getEpochSecond();
            final Long exp = asLong(claims.get("exp"));
            if (exp == null || now - ALLOWED_CLOCK_SKEW_SECONDS >= exp) {
                log.debug("[ServiceTokenVerifier:Reject] reason=expired, exp={}", exp);
                return Optional.empty();
            }
            final String serviceName = firstNonBlankString(
                    claims.get(ServiceTokenConstants.SERVICE_NAME_CLAIM),
                    claims.get("sub"));
            if (serviceName == null) {
                log.debug("[ServiceTokenVerifier:Reject] reason=missing_service_identity");
                return Optional.empty();
            }
            final List<String> roles = asStringList(claims.get(ServiceTokenConstants.ROLES_CLAIM));
            if (!roles.contains(ServiceTokenConstants.INTERNAL_SERVICE_ROLE)) {
                log.debug("[ServiceTokenVerifier:Reject] reason=missing_internal_role, service={}", serviceName);
                return Optional.empty();
            }
            final String tokenId = claims.get("jti") instanceof String s ? s : "";
            return Optional.of(new ServicePrincipal(serviceName, tokenId, roles, Instant.ofEpochSecond(exp)));
        } catch (IllegalArgumentException | GeneralSecurityException ex) {
            log.debug("[ServiceTokenVerifier:Reject] reason=malformed_or_crypto_error, error={}", ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Convenience check validating an HTTP header (such as {@code X-Service-Token}).
     *
     * @param headerValue raw header value
     * @return {@code true} if header contains a valid signed internal service JWT
     */
    public boolean isValidServiceHeader(final String headerValue) {
        return verify(headerValue).isPresent();
    }

    /**
     * Verifies a single RS256 Bearer JWT (user {@code type=access} or {@code type=service})
     * against the shared {@code public_key.pem}. Used for single-JWT propagation across
     * HTTP, gRPC, and MCP boundaries without issuing a second token.
     */
    public Optional<ServicePrincipal> verifyJwt(final String tokenOrHeader) {
        final String token = extractBearerToken(tokenOrHeader);
        if (token == null) return Optional.empty();
        final int firstDot = token.indexOf('.');
        final int lastDot = token.lastIndexOf('.');
        if (firstDot <= 0 || lastDot <= firstDot + 1 || lastDot >= token.length() - 1) return Optional.empty();
        if (token.indexOf('.', firstDot + 1) != lastDot) return Optional.empty();
        final String headerPart = token.substring(0, firstDot);
        final String payloadPart = token.substring(firstDot + 1, lastDot);
        final String signaturePart = token.substring(lastDot + 1);
        final String signingInput = headerPart + "." + payloadPart;
        try {
            final Map<String, Object> header = parseFlatJsonObject(decodeUrlString(headerPart));
            if (!"RS256".equals(header.get("alg"))) {
                return Optional.empty();
            }
            final byte[] signatureBytes = Base64.getUrlDecoder().decode(signaturePart);
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(publicKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(signatureBytes)) {
                return Optional.empty();
            }
            final Map<String, Object> claims = parseFlatJsonObject(decodeUrlString(payloadPart));
            final long now = Instant.now().getEpochSecond();
            final Long exp = asLong(claims.get("exp"));
            if (exp == null || now - ALLOWED_CLOCK_SKEW_SECONDS >= exp) {
                return Optional.empty();
            }
            final String subject = firstNonBlankString(
                    claims.get(ServiceTokenConstants.SERVICE_NAME_CLAIM),
                    claims.get("sub"));
            if (subject == null) {
                return Optional.empty();
            }
            final List<String> roles = asStringList(claims.get(ServiceTokenConstants.ROLES_CLAIM));
            final String tokenId = claims.get("jti") instanceof String s ? s : "";
            return Optional.of(new ServicePrincipal(subject, tokenId, roles, Instant.ofEpochSecond(exp)));
        } catch (IllegalArgumentException | GeneralSecurityException ex) {
            log.debug("[ServiceTokenVerifier:RejectJwt] error={}", ex.getMessage());
            return Optional.empty();
        }
    }

    public boolean isValidJwtHeader(final String headerValue) {
        return verifyJwt(headerValue).isPresent();
    }

    public static boolean isValidInternalSecret(final String providedSecret, final String configuredSecret) {
        if (configuredSecret == null || configuredSecret.isBlank()
                || providedSecret == null || providedSecret.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                configuredSecret.strip().getBytes(StandardCharsets.UTF_8),
                providedSecret.strip().getBytes(StandardCharsets.UTF_8)
        );
    }

    private static final class JsonCursor {
        private final String input;
        private int index;

        private JsonCursor(final String input) {
            this.input = input;
        }

        private void skipWhitespace() {
            while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
                index++;
            }
        }

        private boolean peek(final char expected) {
            return index < input.length() && input.charAt(index) == expected;
        }

        private void advance() {
            index++;
        }

        private boolean isAtEnd() {
            return index >= input.length();
        }

        private void expect(final char expected) {
            if (index >= input.length() || input.charAt(index) != expected) {
                throw new IllegalArgumentException("Expected '" + expected + "' in JWT JSON");
            }
            index++;
        }

        private Object readValue() {
            if (index >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JWT JSON");
            }
            final char c = input.charAt(index);
            return switch (c) {
                case '"' -> readString();
                case '[' -> readStringArray();
                case '{' -> throw new IllegalArgumentException("Nested objects are unsupported in flat JWT parser");
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> readNumber();
            };
        }

        private String readString() {
            expect('"');
            final StringBuilder sb = new StringBuilder();
            while (index < input.length()) {
                final char c = input.charAt(index++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (index >= input.length()) {
                        throw new IllegalArgumentException("Unterminated escape in JWT JSON string");
                    }
                    final char esc = input.charAt(index++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (index + 4 > input.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape in JWT JSON");
                            }
                            sb.append((char) Integer.parseInt(input.substring(index, index + 4), 16));
                            index += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid escape character in JWT JSON");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string in JWT JSON");
        }

        private List<String> readStringArray() {
            expect('[');
            final List<String> items = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                advance();
                return items;
            }
            while (true) {
                skipWhitespace();
                items.add(readString());
                skipWhitespace();
                if (peek(',')) {
                    advance();
                    continue;
                }
                if (peek(']')) {
                    advance();
                    return items;
                }
                throw new IllegalArgumentException("Malformed array in JWT JSON");
            }
        }

        private Object readLiteral(final String literal, final Object result) {
            if (!input.startsWith(literal, index)) {
                throw new IllegalArgumentException("Invalid JSON literal in JWT");
            }
            index += literal.length();
            return result;
        }

        private Number readNumber() {
            final int start = index;
            if (input.charAt(index) == '-') {
                index++;
            }
            while (index < input.length() && Character.isDigit(input.charAt(index))) {
                index++;
            }
            final boolean isDecimal = index < input.length() && (input.charAt(index) == '.'
                    || input.charAt(index) == 'e' || input.charAt(index) == 'E');
            if (isDecimal) {
                while (index < input.length()) {
                    final char c = input.charAt(index);
                    if (Character.isDigit(c) || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                        index++;
                    } else {
                        break;
                    }
                }
                return Double.parseDouble(input.substring(start, index));
            }
            if (index == start) {
                throw new IllegalArgumentException("Invalid JSON number in JWT");
            }
            return Long.parseLong(input.substring(start, index));
        }
    }

    /**
     * Verified identity extracted from an internal service JWT.
     */
    public record ServicePrincipal(String serviceName, String tokenId, List<String> roles, Instant expiresAt) {
    }
}
