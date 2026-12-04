package com.banking.user.security.service.impl;

import com.banking.user.properties.KeysPathProperties;
import com.banking.user.security.load.LoadKey;
import com.banking.user.security.service.ExtractClaim;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.PublicKey;
import java.util.UUID;

@Slf4j
@Service
public class ExtractClaimImpl implements ExtractClaim {

    private final PublicKey publicKey;

    public ExtractClaimImpl(KeysPathProperties keysPathProperties) {
        this.publicKey = LoadKey.loadPublicKey(keysPathProperties.publicKeyPath());
    }

    @Override
    public UUID getUserIdFromAccessToken(final Claims claims) {
        final String subject = claims.getSubject();
        try {
            return UUID.fromString(subject);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override
    public String getUsernameFromAccessToken(final Claims claims) {
        final String username = claims.get("username", String.class);
        return (username != null && !username.isBlank()) ? username : null;
    }

    @Override
    public Claims validateAndParseToken(final String token) {
        try {
            if (token == null || token.isBlank()) {
                throw new JwtException("JWT token is missing");
            }
            if (token.chars().filter(ch -> ch == '.').count() != 2) {
                throw new JwtException("Invalid JWT compact format");
            }
            return Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (MalformedJwtException | ExpiredJwtException | UnsupportedJwtException | IllegalArgumentException ex) {
            log.error("JWT validation failed: {}", ex.getMessage());
            throw new JwtException("Invalid or expired JWT", ex);
        }
    }

    @Override
    public boolean isAccessToken(final Claims claims) {
        return "access".equals(claims.get("type", String.class));
    }
}
