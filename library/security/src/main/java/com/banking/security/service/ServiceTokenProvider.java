package com.banking.security.service;

import com.banking.security.util.LoadKey;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Thread-safe, leak-free RS256 service JWT provider backed by a classpath RSA private key.
 * Caches a single immutable token slot and refreshes lazily ahead of expiry.
 */
@Slf4j
public class ServiceTokenProvider {

    private static final long MIN_TTL_SECONDS = 15L;
    private static final long REFRESH_WINDOW_SECONDS = 10L;
    private static final String HEADER_JSON = "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\""
            + ServiceTokenConstants.KEY_ID + "\"}";
    private static final String ENCODED_HEADER = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));

    private final String serviceName;
    private final RSAPrivateKey privateKey;
    private final long ttlSeconds;
    private volatile CachedToken cachedToken;

    /**
     * Creates a provider loading the RSA private key from classpath or filesystem.
     *
     * @param serviceName        logical name of the calling microservice
     * @param privateKeyLocation path to the PKCS#8 PEM private key
     * @param ttlSeconds         token lifetime in seconds (minimum 15 seconds)
     */
    public ServiceTokenProvider(final String serviceName, final String privateKeyLocation, final long ttlSeconds) {
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
        if (ttlSeconds < MIN_TTL_SECONDS) {
            throw new IllegalArgumentException("Service token TTL must be at least " + MIN_TTL_SECONDS + " seconds");
        }
        try {
            this.privateKey = Objects.requireNonNull(LoadKey.loadPrivateKey(privateKeyLocation),
                    "Loaded service private key must not be null");
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize service private key from: " + privateKeyLocation, ex);
        }
        this.serviceName = serviceName.strip();
        this.ttlSeconds = ttlSeconds;
        log.info("[ServiceTokenProvider:Init] service={}, ttlSeconds={}", this.serviceName, this.ttlSeconds);
    }

    /**
     * Returns an active RS256 service JWT, refreshing it only when within the refresh window.
     *
     * @return compact signed JWT string
     */
    public String getServiceToken() {
        final long now = Instant.now().getEpochSecond();
        final CachedToken current = this.cachedToken;
        if (current != null && now < current.refreshAtEpochSecond()) {
            return current.token();
        }
        synchronized (this) {
            final CachedToken rechecked = this.cachedToken;
            final long refreshedNow = Instant.now().getEpochSecond();
            if (rechecked != null && refreshedNow < rechecked.refreshAtEpochSecond()) {
                return rechecked.token();
            }
            final String freshToken = signServiceJwt(refreshedNow);
            final long refreshAt = refreshedNow + Math.max(5L, this.ttlSeconds - REFRESH_WINDOW_SECONDS);
            this.cachedToken = new CachedToken(freshToken, refreshAt);
            log.debug("[ServiceTokenProvider:Issued] service={}, expiresAt={}",
                    this.serviceName, refreshedNow + this.ttlSeconds);
            return freshToken;
        }
    }

    /**
     * Returns the configured caller service name.
     *
     * @return service identifier
     */
    public String getServiceName() {
        return serviceName;
    }

    private String signServiceJwt(final long issuedAtEpochSecond) {
        final long expiresAt = issuedAtEpochSecond + ttlSeconds;
        final String escapedService = escapeJson(serviceName);
        final String payloadJson = "{\"iss\":\"" + ServiceTokenConstants.ISSUER + "\","
                + "\"sub\":\"" + escapedService + "\","
                + "\"jti\":\"" + UUID.randomUUID() + "\","
                + "\"iat\":" + issuedAtEpochSecond + ","
                + "\"exp\":" + expiresAt + ","
                + "\"" + ServiceTokenConstants.TOKEN_TYPE_CLAIM + "\":\"" + ServiceTokenConstants.SERVICE_TOKEN_TYPE + "\","
                + "\"" + ServiceTokenConstants.SERVICE_NAME_CLAIM + "\":\"" + escapedService + "\","
                + "\"" + ServiceTokenConstants.ROLES_CLAIM + "\":[\"" + ServiceTokenConstants.INTERNAL_SERVICE_ROLE + "\"]}";

        final String encodedPayload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        final String signingInput = ENCODED_HEADER + "." + encodedPayload;
        try {
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            final String encodedSig = Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(signature.sign());
            return signingInput + "." + encodedSig;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to sign service JWT for service: " + serviceName, ex);
        }
    }

    private static String escapeJson(final String value) {
        final StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private record CachedToken(String token, long refreshAtEpochSecond) {
    }
}
