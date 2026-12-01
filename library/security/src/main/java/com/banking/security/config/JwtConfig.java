package com.banking.security.config;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.util.LoadKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.nio.charset.StandardCharsets;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;

/**
 * Dual-key RS256 JWT configuration:
 * verifies user tokens against {@code key/public_key.pem} and internal service tokens
 * ({@code kid=internal-service}) against {@code key/service_public_key.pem}.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({JwtDecoder.class, NimbusJwtDecoder.class})
public class JwtConfig {

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location:key/public_key.pem}")
            final String publicKeyLocation,
            @Value("${banking.security.service-token.public-key-location:classpath:key/service_public_key.pem}")
            final String servicePublicKeyLocation) throws Exception {
        if (publicKeyLocation == null || publicKeyLocation.isBlank()) {
            throw new IllegalStateException("JWT public key location must not be blank");
        }
        log.info("[JwtConfig:Init] userPublicKey={}, servicePublicKey={}", publicKeyLocation, servicePublicKeyLocation);
        final RSAPublicKey userPublicKey = LoadKey.loadPublicKey(publicKeyLocation);
        final JwtDecoder userDecoder = NimbusJwtDecoder.withPublicKey(userPublicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();

        final JwtDecoder serviceDecoder;
        if (servicePublicKeyLocation != null && !servicePublicKeyLocation.isBlank()) {
            final RSAPublicKey servicePublicKey = LoadKey.loadPublicKey(servicePublicKeyLocation);
            serviceDecoder = NimbusJwtDecoder.withPublicKey(servicePublicKey)
                    .signatureAlgorithm(SignatureAlgorithm.RS256)
                    .build();
        } else {
            serviceDecoder = null;
        }

        return token -> decodeToken(token, userDecoder, serviceDecoder);
    }

    private static Jwt decodeToken(
            final String token,
            final JwtDecoder userDecoder,
            final JwtDecoder serviceDecoder) {
        if (serviceDecoder != null && isServiceKeyToken(token)) {
            final Jwt jwt = serviceDecoder.decode(token);
            final String type = jwt.getClaimAsString(ServiceTokenConstants.TOKEN_TYPE_CLAIM);
            final List<String> roles = jwt.getClaimAsStringList(ServiceTokenConstants.ROLES_CLAIM);
            if (!ServiceTokenConstants.SERVICE_TOKEN_TYPE.equals(type)
                    || roles == null
                    || !roles.contains(ServiceTokenConstants.INTERNAL_SERVICE_ROLE)) {
                throw new JwtException("Invalid internal service token claims");
            }
            return jwt;
        }
        final Jwt jwt = userDecoder.decode(token);
        if (ServiceTokenConstants.SERVICE_TOKEN_TYPE.equals(jwt.getClaimAsString(ServiceTokenConstants.TOKEN_TYPE_CLAIM))) {
            throw new JwtException("User key cannot issue service tokens");
        }
        return jwt;
    }

    private static boolean isServiceKeyToken(final String token) {
        if (token == null) {
            return false;
        }
        final int firstDot = token.indexOf('.');
        if (firstDot <= 0) {
            return false;
        }
        try {
            final String header = new String(
                    Base64.getUrlDecoder().decode(token.substring(0, firstDot)),
                    StandardCharsets.UTF_8);
            return header.contains("\"" + ServiceTokenConstants.KEY_ID + "\"");
        } catch (IllegalArgumentException _) {
            return false;
        }
    }
}
