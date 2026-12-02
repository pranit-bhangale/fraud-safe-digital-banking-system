package com.banking.security.config;

import com.banking.security.service.ServiceTokenVerifier;
import com.banking.security.util.LoadKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.security.interfaces.RSAPublicKey;

/**
 * Auto-configuration for service-to-service JWT verification.
 * Uses the same public key as user authentication via Spring Security OAuth2 property:
 * spring.security.oauth2.resourceserver.jwt.public-key-location
 * No fallback to separate service keys or private keys.
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "spring.security.oauth2.resourceserver.jwt", name = "public-key-location")
public class ServiceTokenAutoConfiguration {

    @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location:key/public_key.pem}")
    private String publicKeyLocation;

    @Bean
    @ConditionalOnMissingBean(ServiceTokenVerifier.class)
    public ServiceTokenVerifier serviceTokenVerifier() throws Exception {
        RSAPublicKey publicKey = LoadKey.loadPublicKey(publicKeyLocation);
        return new ServiceTokenVerifier(publicKey);
    }
}