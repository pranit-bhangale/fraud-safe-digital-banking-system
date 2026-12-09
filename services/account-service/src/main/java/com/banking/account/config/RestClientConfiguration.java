package com.banking.account.config;

import com.banking.account.client.UserHttpClient;
import com.banking.security.service.ServiceHttpClientFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers declarative {@code RestClient} / {@code @HttpExchange} proxies for inter-service HTTP calls.
 */
@Configuration(proxyBeanMethods = false)
public class RestClientConfiguration {

    @Bean
    public UserHttpClient userHttpClient(
            final ServiceHttpClientFactory clientFactory,
            final ObjectProvider<LoadBalancerInterceptor> loadBalancerInterceptorProvider,
            @Value("${user.service.url:http://localhost:8081}") final String userServiceUrl) {
        return clientFactory.createClient(
                userServiceUrl,
                UserHttpClient.class,
                loadBalancerInterceptorProvider.getIfAvailable()
        );
    }
}
