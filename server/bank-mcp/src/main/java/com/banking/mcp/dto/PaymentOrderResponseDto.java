package com.banking.mcp.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Payment order settlement and details DTO.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentOrderResponseDto(
        UUID id,
        String orderReference,
        UUID merchantId,
        UUID userId,
        String customerAccountNo,
        BigDecimal amount,
        String currency,
        String status,
        UUID transactionId,
        String failureReason,
        Instant createdAt
) {
}
