package com.banking.gateway.filter;

import com.banking.gateway.config.GatewayPublicEndpointProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Edge-gateway filter that enforces distributed JWT revocation backed by Redis.
 * Runs before Spring Security resource-server authentication so logged-out tokens
 * are immediately rejected across all gateway instances and downstream routes.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
@RequiredArgsConstructor
public class TokenRevocationFilter extends OncePerRequestFilter {

    public static final String REVOKED_KEY_PREFIX = "auth:revoked:jwt:";

    private final StringRedisTemplate redisTemplate;
    private final GatewayPublicEndpointProvider publicEndpointProvider;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI();
        return Arrays.stream(publicEndpointProvider.publicEndpoints())
                .anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String token = resolveBearerToken(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            String key = REVOKED_KEY_PREFIX + sha256Hex(token);
            if (Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
                log.warn("Rejected revoked JWT at gateway for path={}", request.getRequestURI());
                writeProblem(response, HttpStatus.UNAUTHORIZED,
                        "Token has been revoked. Please sign in again.",
                        "https://banking.com/errors/token-revoked",
                        request.getRequestURI());
                return;
            }
        } catch (Exception ex) {
            log.error("Redis revocation check failed (fail-closed) for path={}: {}",
                    request.getRequestURI(), ex.getMessage());
            writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE,
                    "Authentication revocation service temporarily unavailable.",
                    "https://banking.com/errors/revocation-unavailable",
                    request.getRequestURI());
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveBearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).strip();
            return token.isBlank() ? null : token;
        }
        return null;
    }

    private void writeProblem(
            HttpServletResponse response,
            HttpStatus status,
            String detail,
            String typeUri,
            String path) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        problem.setType(URI.create(typeUri));
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("path", path);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(problem));
    }

    public static String sha256Hex(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
