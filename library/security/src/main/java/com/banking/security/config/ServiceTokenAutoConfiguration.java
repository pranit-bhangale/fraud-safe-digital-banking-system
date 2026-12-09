package com.banking.security.config;

import com.banking.security.service.ServiceAuthRestClientInterceptor;
import com.banking.security.service.ServiceHttpClientFactory;
import com.banking.security.service.ServiceTokenVerifier;
import com.banking.security.util.LoadKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

import java.security.interfaces.RSAPublicKey;

/**
 * Auto-configuration for single-JWT RS256 verification and propagation across downstream services.
 * All downstream services verify tokens with the shared {@code public_key.pem} and forward
 * the user's single {@code Authorization: Bearer <jwt>} without minting a second JWT.
 */
@AutoConfiguration
public class ServiceTokenAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ServiceTokenVerifier.class)
    @ConditionalOnProperty(prefix = "spring.security.oauth2.resourceserver.jwt", name = "public-key-location")
    public ServiceTokenVerifier serviceTokenVerifier(
            @Value("${spring.security.oauth2.resourceserver.jwt.public-key-location:key/public_key.pem}") final String publicKeyLocation)
            throws Exception {
        RSAPublicKey publicKey = LoadKey.loadPublicKey(publicKeyLocation);
        return new ServiceTokenVerifier(publicKey);
    }

    @Bean
    @ConditionalOnClass(RestClient.class)
    @ConditionalOnMissingBean(ServiceAuthRestClientInterceptor.class)
    public ServiceAuthRestClientInterceptor serviceAuthRestClientInterceptor(
            @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}") final String internalSecret) {
        return new ServiceAuthRestClientInterceptor(internalSecret);
    }

    @Bean
    @ConditionalOnClass(RestClient.class)
    @ConditionalOnMissingBean(ServiceHttpClientFactory.class)
    public ServiceHttpClientFactory serviceHttpClientFactory(
            final ServiceAuthRestClientInterceptor authInterceptor) {
        return new ServiceHttpClientFactory(authInterceptor);
    }
}
