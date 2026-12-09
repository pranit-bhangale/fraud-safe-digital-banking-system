package com.banking.account.dto;

import com.banking.account.model.AccountStatus;
import com.banking.account.model.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Lightweight account operational status summary for internal transfer verification")
public record AccountStatusResponse(
        @Schema(description = "14-digit account number", example = "10000000000001")
        Long accountNo,

        @Schema(description = "Account type", example = "SAVING")
        AccountType type,

        @Schema(description = "Account operational status", example = "ACTIVE")
        AccountStatus status,

        @Schema(description = "Daily transfer limit configured for the account type", example = "25000.00")
        BigDecimal dailyTransferLimit
) {
    public AccountStatusResponse(Long accountNo, AccountType type, AccountStatus status) {
        this(accountNo, type, status, type != null ? type.getDailyTransferLimit() : null);
    }
}
