package com.banking.account.dto;

import com.banking.account.model.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Builder;

import java.math.BigDecimal;

@Builder
@Schema(description = "Bank account opening request payload")
public record AccountCreationRequest(
        @Schema(description = "Type of bank account", example = "SAVING", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Account type is required")
        AccountType type,

        @Schema(description = "Initial deposit amount (must meet minimum for account type)", example = "1000.00", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Initial balance is required")
        @PositiveOrZero(message = "Balance cannot be negative")
        @Digits(integer = 15, fraction = 2, message = "Balance must have at most 15 integer digits and 2 decimal places")
        BigDecimal balance
) {
}
