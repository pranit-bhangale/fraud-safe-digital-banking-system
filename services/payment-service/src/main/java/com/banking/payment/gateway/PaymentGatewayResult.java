package com.banking.payment.gateway;

import java.util.UUID;

/**
 * Outcome returned by a {@link PaymentGateway} implementation.
 */
public record PaymentGatewayResult(
        boolean success,
        UUID transactionId,
        String failureReason
) {
    public static PaymentGatewayResult succeeded(UUID transactionId) {
        return new PaymentGatewayResult(true, transactionId, null);
    }

    public static PaymentGatewayResult failed(String reason) {
        return new PaymentGatewayResult(false, null, reason);
    }
}
