package com.banking.security.config;

import com.banking.security.service.ServiceAuthRestClientInterceptor;
import com.banking.security.service.ServiceHttpClientFactory;
import com.banking.security.service.ServiceTokenProvider;
import com.banking.security.service.ServiceTokenVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Auto-configuration for classpath RSA key-backed service-to-service JWT issuance and verification.
 */
@AutoConfiguration
@EnableConfigurationProperties(ServiceSecurityProperties.class)
@ConditionalOnProperty(prefix = "banking.security.service-token", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ServiceTokenAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ServiceTokenProvider.class)
    public ServiceTokenProvider serviceTokenProvider(
            final ServiceSecurityProperties properties,
            @Value("${spring.application.name:banking-service}") final String applicationName) {
        final String effectiveName = (properties.serviceName() != null && !properties.serviceName().isBlank())
                ? properties.serviceName()
                : applicationName;
        final String keyPath = (properties.privateKeyLocation() != null && !properties.privateKeyLocation().isBlank())
                ? properties.privateKeyLocation()
                : "classpath:key/service_private_key.pem";
        final long ttl = properties.ttlSeconds() >= 15L ? properties.ttlSeconds() : 60L;
        return new ServiceTokenProvider(effectiveName, keyPath, ttl);
    }

    @Bean
    @ConditionalOnMissingBean(ServiceTokenVerifier.class)
    public ServiceTokenVerifier serviceTokenVerifier(final ServiceSecurityProperties properties) {
        final String keyPath = (properties.publicKeyLocation() != null && !properties.publicKeyLocation().isBlank())
                ? properties.publicKeyLocation()
                : "classpath:key/service_public_key.pem";
        return new ServiceTokenVerifier(keyPath);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({ClientHttpRequestInterceptor.class, RequestContextHolder.class, RestClient.class})
    static class WebClientInterceptorConfiguration {

        @Bean
        @ConditionalOnMissingBean(ServiceAuthRestClientInterceptor.class)
        public ServiceAuthRestClientInterceptor serviceAuthRestClientInterceptor(
                final ServiceTokenProvider serviceTokenProvider) {
            return new ServiceAuthRestClientInterceptor(serviceTokenProvider);
        }

        @Bean
        @ConditionalOnMissingBean(ServiceHttpClientFactory.class)
        public ServiceHttpClientFactory serviceHttpClientFactory(
                final ServiceAuthRestClientInterceptor interceptor) {
            return new ServiceHttpClientFactory(interceptor);
        }
    }
}
