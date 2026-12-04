package com.banking.transaction.dto;

import com.banking.transaction.model.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

import java.math.BigDecimal;

/**
 * Inbound payload for initiating a financial transaction.
 */
@Builder
@Schema(description = "Transaction initiation payload")
public record TransactionRequest(

        @Schema(description = "Sender/target 14-digit account number", example = "10000000000001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Sender account number is required")
        @Min(value = 10_000_000_000_000L, message = "Sender account number must be a 14-digit integer")
        @Max(value = 99_999_999_999_999L, message = "Sender account number must be a 14-digit integer")
        Long senderAccountNo,

        @Schema(description = "Receiver 14-digit account number (required for TRANSFER)", example = "10000000000002")
        @Min(value = 10_000_000_000_000L, message = "Receiver account number must be a 14-digit integer")
        @Max(value = 99_999_999_999_999L, message = "Receiver account number must be a 14-digit integer")
        Long receiverAccountNo,

        @Schema(description = "Transaction amount", example = "250.00", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Amount is required")
        @DecimalMin(value = "0.01", message = "Amount must be strictly greater than zero")
        BigDecimal amount,

        @Schema(description = "Transaction type (TRANSFER, DEPOSIT, WITHDRAWAL, CREDIT, DEBIT)", example = "TRANSFER")
        TransactionType transactionType,

        @Schema(description = "Source account type (auto-resolved from account if omitted)", example = "SAVING")
        String accountType,

        @Schema(description = "Transaction memo / description", example = "Monthly rent payment")
        String description
) {
}
