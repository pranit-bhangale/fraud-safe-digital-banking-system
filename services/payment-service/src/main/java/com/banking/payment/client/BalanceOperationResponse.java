package com.banking.payment.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Outcome returned by {@code account-service} balance operations.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BalanceOperationResponse(
        boolean success,
        UUID transactionId,
        UUID sagaId,
        String accountNo,
        BigDecimal newBalance,
        String message
) {
}
