package com.banking.mcp.config;

import com.banking.mcp.client.AccountApiClient;
import com.banking.mcp.client.PaymentApiClient;
import com.banking.mcp.client.TransactionApiClient;
import com.banking.mcp.factory.BackendClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BackendClientConfig {

    @Bean
    public AccountApiClient accountApiClient(BackendClientFactory factory) {
        return factory.create("account-service", AccountApiClient.class);
    }

    @Bean
    public TransactionApiClient transactionApiClient(BackendClientFactory factory) {
        return factory.create("transaction-service", TransactionApiClient.class);
    }

    @Bean
    public PaymentApiClient paymentApiClient(BackendClientFactory factory) {
        return factory.create("payment-service", PaymentApiClient.class);
    }
}
