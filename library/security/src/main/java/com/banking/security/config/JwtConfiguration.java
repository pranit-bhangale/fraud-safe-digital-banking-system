package com.banking.security.config;

import com.banking.security.util.LoadKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.interfaces.RSAPublicKey;

/**
 * Single-key RS256 JWT configuration:
 * verifies all tokens against {@code key/public_key.pem}.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({JwtDecoder.class, NimbusJwtDecoder.class})
public class JwtConfiguration {

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location:key/public_key.pem}") final String publicKeyLocation) throws Exception {
        if (publicKeyLocation == null || publicKeyLocation.isBlank()) {
            throw new IllegalStateException("JWT public key location must not be blank");
        }
        log.info("[JwtConfig:Init] userPublicKey={}", publicKeyLocation);
        final RSAPublicKey userPublicKey = LoadKey.loadPublicKey(publicKeyLocation);
        return NimbusJwtDecoder.withPublicKey(userPublicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
    }
}