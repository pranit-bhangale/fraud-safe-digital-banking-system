package com.banking.mcp.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Account information and ledger history DTO.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccountDetailDto(
        UserInfoDto user,
        AccountInfoDto account
) {

    public record UserInfoDto(
            UUID userId,
            String firstName,
            String lastName,
            String email
    ) {
    }

    public record AccountInfoDto(
            UUID id,
            String accountNo,
            String type,
            String status,
            BigDecimal balance,
            PaginatedHistoryDto history
    ) {
    }

    public record TransactionHistoryDto(
            UUID transactionId,
            String referenceNo,
            String type,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String description,
            Instant transactionDate
    ) {
    }

    public record PaginatedHistoryDto(
            List<TransactionHistoryDto> transactions,
            int page,
            int size,
            long totalElements,
            int totalPages,
            Boolean hasNext,
            Boolean hasPrevious
    ) {
    }
}
