package com.banking.mcp.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Transaction status and details DTO.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransactionResponseDto(
        boolean status,
        UUID transactionId,
        UUID userId,
        String referenceNo,
        String senderAccountNo,
        String receiverAccountNo,
        String type,
        String transactionStatus,
        BigDecimal amount,
        BigDecimal balanceAfter,
        Integer fraudScore,
        String description,
        String message,
        Instant transactionDate
) {
}
