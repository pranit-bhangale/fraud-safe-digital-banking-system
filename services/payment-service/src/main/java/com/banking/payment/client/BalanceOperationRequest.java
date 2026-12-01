package com.banking.payment.client;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Payload sent to {@code account-service} to debit an account for payment settlement.
 */
public record BalanceOperationRequest(
        UUID transactionId,
        UUID sagaId,
        BigDecimal amount
) {
}
