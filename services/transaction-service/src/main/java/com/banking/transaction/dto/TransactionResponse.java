package com.banking.transaction.dto;

import com.banking.transaction.model.SagaState;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * API response representing the complete state of a transaction and its Saga orchestration.
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Complete transaction execution, Saga state, and fraud evaluation response")
public record TransactionResponse(
        @Schema(description = "Transaction unique UUID", example = "660e8400-e29b-41d4-a716-446655440001")
        UUID transactionId,

        @Schema(description = "Customer owner UUID", example = "550e8400-e29b-41d4-a716-446655440000")
        UUID userId,

        @Schema(description = "Unique human-readable transaction reference number", example = "TXN-1732737600000-ABCDEF12")
        String referenceNo,

        @Schema(description = "Sender/source 14-digit account number", example = "10000000000001")
        Long senderAccountNo,

        @Schema(description = "Receiver 14-digit account number (for TRANSFER)", example = "10000000000002")
        Long receiverAccountNo,

        @Schema(description = "Source account category", example = "SAVING")
        String accountType,

        @Schema(description = "Transaction type", example = "TRANSFER")
        TransactionType type,

        @Schema(description = "Current lifecycle status (PENDING, COMPLETED, REJECTED_FRAUD, FAILED)", example = "COMPLETED")
        TransactionStatus transactionStatus,

        @Schema(description = "Distributed Saga instance UUID", example = "770e8400-e29b-41d4-a716-446655440002")
        UUID sagaId,

        @Schema(description = "Current Saga orchestration state", example = "COMPLETED")
        SagaState sagaState,

        @Schema(description = "Transaction amount", example = "250.00")
        BigDecimal amount,

        @Schema(description = "Account balance following transaction completion", example = "750.00")
        BigDecimal balanceAfter,

        @Schema(description = "Real-time AI fraud risk score (0-100)", example = "0")
        Integer fraudScore,

        @Schema(description = "Rejection or failure details if transaction did not complete")
        String rejectionReasons,

        @Schema(description = "Transaction memo", example = "Monthly rent payment")
        String description,

        @Schema(description = "Informational status message", example = "Transaction completed successfully")
        String message,

        @Schema(description = "Timestamp when transaction was recorded")
        Instant transactionDate
) {
}
