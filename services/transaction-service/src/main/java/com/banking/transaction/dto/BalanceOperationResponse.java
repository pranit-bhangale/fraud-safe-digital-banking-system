package com.banking.transaction.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Response payload for balance operations from account-service.
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BalanceOperationResponse(
        boolean success,
        UUID transactionId,
        UUID sagaId,
        String accountNo,
        BigDecimal newBalance,
        String message
) {

    public static BalanceOperationResponse success(
            UUID transactionId,
            UUID sagaId,
            String accountNo,
            BigDecimal newBalance,
            String message
    ) {
        return BalanceOperationResponse.builder()
                .success(true)
                .transactionId(transactionId)
                .sagaId(sagaId)
                .accountNo(accountNo)
                .newBalance(newBalance)
                .message(message)
                .build();
    }

    public static BalanceOperationResponse failure(
            UUID transactionId,
            UUID sagaId,
            String accountNo,
            BigDecimal currentBalance,
            String message
    ) {
        return BalanceOperationResponse.builder()
                .success(false)
                .transactionId(transactionId)
                .sagaId(sagaId)
                .accountNo(accountNo)
                .newBalance(currentBalance)
                .message(message)
                .build();
    }
}