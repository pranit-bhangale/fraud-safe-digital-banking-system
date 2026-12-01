package com.banking.user.store;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

/**
 * Distributed Redis-backed token revocation store with automatic TTL expiration.
 * Stores SHA-256 hashes of revoked JWTs so raw bearer tokens are never persisted in Redis.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TokenBlacklist {

    public static final String KEY_PREFIX = "auth:revoked:jwt:";
    private static final Duration MAX_TTL = Duration.ofDays(365);

    private final StringRedisTemplate redisTemplate;

    public void blacklist(final String token, final Duration ttl) {
        if (token == null || token.isBlank()
                || ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Invalid token or TTL");
        }
        final Duration effectiveTtl = ttl.compareTo(MAX_TTL) > 0 ? MAX_TTL : ttl;
        final String key = buildKey(token);
        this.redisTemplate.opsForValue().set(key, "revoked", effectiveTtl);
        log.debug("Blacklisted token hash in Redis with TTL {}s", effectiveTtl.toSeconds());
    }

    public boolean isBlacklisted(final String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(this.redisTemplate.hasKey(buildKey(token)));
    }

    public void remove(final String token) {
        if (token != null && !token.isBlank()) {
            this.redisTemplate.delete(buildKey(token));
        }
    }

    public static String buildKey(final String token) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            final byte[] hash = digest.digest(token.strip().getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
