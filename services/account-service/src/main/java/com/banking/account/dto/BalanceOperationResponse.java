package com.banking.account.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Result of a balance mutation operation")
public record BalanceOperationResponse(
        @Schema(description = "Whether the balance operation succeeded", example = "true")
        boolean success,

        @Schema(description = "Transaction UUID", example = "660e8400-e29b-41d4-a716-446655440001")
        UUID transactionId,

        @Schema(description = "Saga UUID", example = "770e8400-e29b-41d4-a716-446655440002")
        UUID sagaId,

        @Schema(description = "Target 14-digit account number", example = "10000000000001")
        Long accountNo,

        @Schema(description = "Account balance after operation", example = "750.00")
        BigDecimal newBalance,

        @Schema(description = "Status or failure message", example = "Balance operation executed successfully")
        String message
) {
    public static BalanceOperationResponse success(
            UUID transactionId, UUID sagaId, Long accountNo,
            BigDecimal newBalance, String message) {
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
            UUID transactionId, UUID sagaId, Long accountNo,
            BigDecimal currentBalance, String message) {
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
