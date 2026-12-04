package com.banking.transaction.config;

import com.banking.security.service.ServiceHttpClientFactory;
import com.banking.transaction.client.AccountClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers declarative {@code RestClient} / {@code @HttpExchange} proxies for inter-service calls.
 */
@Configuration(proxyBeanMethods = false)
public class RestClientConfiguration {

    @Bean
    public AccountClient accountClient(
            final ServiceHttpClientFactory clientFactory,
            final ObjectProvider<LoadBalancerInterceptor> loadBalancerInterceptorProvider,
            @Value("${account.service.url:http://localhost:8082}") final String accountServiceUrl) {
        return clientFactory.createClient(
                accountServiceUrl,
                AccountClient.class,
                loadBalancerInterceptorProvider.getIfAvailable()
        );
    }
}
