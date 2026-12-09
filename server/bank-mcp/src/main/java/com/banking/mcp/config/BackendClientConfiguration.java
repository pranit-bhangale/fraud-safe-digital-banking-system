package com.banking.mcp.config;

import com.banking.mcp.client.AccountApiClient;
import com.banking.mcp.client.PaymentApiClient;
import com.banking.mcp.client.TransactionApiClient;
import com.banking.mcp.factory.ClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BackendClientConfiguration {

    @Bean
    public AccountApiClient accountApiClient(ClientFactory factory) {
        return factory.create("account-service", AccountApiClient.class);
    }

    @Bean
    public TransactionApiClient transactionApiClient(ClientFactory factory) {
        return factory.create("transaction-service", TransactionApiClient.class);
    }

    @Bean
    public PaymentApiClient paymentApiClient(ClientFactory factory) {
        return factory.create("payment-service", PaymentApiClient.class);
    }
}
