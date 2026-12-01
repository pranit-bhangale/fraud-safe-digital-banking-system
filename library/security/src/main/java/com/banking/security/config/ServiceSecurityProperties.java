package com.banking.security.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for classpath-key-backed inter-service JWT signing and verification.
 */
@ConfigurationProperties(prefix = "banking.security.service-token")
public record ServiceSecurityProperties(
        boolean enabled,
        String serviceName,
        String privateKeyLocation,
        String publicKeyLocation,
        long ttlSeconds
) {
    public ServiceSecurityProperties() {
        this(
                true,
                "",
                "classpath:key/service_private_key.pem",
                "classpath:key/service_public_key.pem",
                60L
        );
    }
}
