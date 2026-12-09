package com.banking.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

@Builder
@Schema(description = "Merchant payment order creation payload")
public record CreatePaymentOrderRequest(
        @Schema(description = "Merchant unique UUID", example = "990e8400-e29b-41d4-a716-446655440004", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Merchant ID is required")
        UUID merchantId,

        @Schema(description = "Customer 14-digit account number to charge", example = "10000000000001", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Customer account number is required")
        @Min(value = 10_000_000_000_000L, message = "Customer account number must be a 14-digit integer")
        @Max(value = 99_999_999_999_999L, message = "Customer account number must be a 14-digit integer")
        Long customerAccountNo,

        @Schema(description = "Payment order amount", example = "99.99", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "Payment amount is required")
        @DecimalMin(value = "0.01", message = "Payment amount must be greater than zero")
        BigDecimal amount,

        @Schema(description = "Payment currency code (3-letter ISO)", example = "USD", defaultValue = "USD")
        String currency
) {
    public CreatePaymentOrderRequest {
        if (currency == null || currency.isBlank()) {
            currency = "USD";
        }
    }
}
