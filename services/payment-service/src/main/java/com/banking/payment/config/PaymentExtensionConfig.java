package com.banking.payment.config;

import com.banking.payment.client.AccountClient;
import com.banking.payment.client.BalanceOperationRequest;
import com.banking.payment.client.BalanceOperationResponse;
import com.banking.payment.gateway.PaymentGateway;
import com.banking.payment.gateway.PaymentGatewayResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

/**
 * Registers default pluggable payment extension beans when no external
 * payment gateway adapter is supplied.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
public class PaymentExtensionConfig {

    @Bean
    @ConditionalOnMissingBean(PaymentGateway.class)
    public PaymentGateway defaultPaymentGateway(final AccountClient accountClient) {
        return order -> {
            final UUID correlationTxnId = order.getId() != null ? order.getId() : UUID.randomUUID();
            try {
                final BalanceOperationResponse response = accountClient.debitBalance(
                        order.getCustomerAccountNo(),
                        new BalanceOperationRequest(correlationTxnId, correlationTxnId, order.getAmount())
                );
                if (response == null || !response.success()) {
                    final String reason = response != null && response.message() != null
                            ? response.message()
                            : "Account debit rejected";
                    log.warn("[PaymentGateway:DebitRejected] orderRef={}, account={}, reason={}",
                            order.getOrderReference(), order.getCustomerAccountNo(), reason);
                    return PaymentGatewayResult.failed(reason);
                }
                final UUID settlementTxnId = response.transactionId() != null ? response.transactionId() : correlationTxnId;
                log.info("[PaymentGateway:Settled] orderRef={}, account={}, txnId={}, newBalance={}",
                        order.getOrderReference(), order.getCustomerAccountNo(), settlementTxnId, response.newBalance());
                return PaymentGatewayResult.succeeded(settlementTxnId);
            } catch (Exception ex) {
                log.error("[PaymentGateway:DebitError] orderRef={}, account={}, error={}",
                        order.getOrderReference(), order.getCustomerAccountNo(), ex.getMessage());
                return PaymentGatewayResult.failed("Payment debit failed: " + ex.getMessage());
            }
        };
    }
}
