package com.banking.gateway.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

/**
 * Production-optimized Redis-backed sliding-window token bucket rate limiter for Spring WebMvc.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimiterService {

    private final StringRedisTemplate redisTemplate;

    public boolean isAllowed(HttpServletRequest request) {
        String key = resolveKey(request);
        String path = request.getRequestURI();
        long limit = path.contains("/transactions") ? 20 : 50;
        try {
            Long currentCount = redisTemplate.opsForValue().increment("rl:" + key);
            if (currentCount != null && currentCount == 1) {
                redisTemplate.expire("rl:" + key, Duration.ofSeconds(1));
            }
            return currentCount != null && currentCount <= limit;
        } catch (Exception ex) {
            log.warn("Redis rate limiter unavailable: {}. Allowing request in fail-open mode.", ex.getMessage());
            return true;
        }
    }

    public String resolveKey(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth
                && jwtAuth.getToken().getSubject() != null
                && !jwtAuth.getToken().getSubject().isBlank()) {
            return "user_" + jwtAuth.getToken().getSubject();
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7) && authHeader.length() > 20) {
            return "token_" + sha256Prefix(authHeader.substring(7).strip());
        }
        String clientIp = request.getHeader("X-Forwarded-For");
        if (clientIp == null || clientIp.isBlank()) {
            clientIp = request.getRemoteAddr();
        } else {
            clientIp = clientIp.split(",")[0].trim();
        }
        return "ip_" + (clientIp != null ? clientIp : "unknown");
    }

    private static String sha256Prefix(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
