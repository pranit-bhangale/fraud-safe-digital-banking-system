package com.banking.transaction.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Minimal account projection received from account-service.
 */
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record AccountDto(AccountInformationDto account) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountInformationDto(
            UUID userId,
            String type,
            String status,
            BigDecimal balance,
            BigDecimal reservedBalance,
            BigDecimal availableBalance,
            BigDecimal dailyTransferLimit
    ) {
        public AccountInformationDto(UUID userId, String status) {
            this(userId, null, status, null, null, null, null);
        }

        public AccountInformationDto(UUID userId, String type, String status) {
            this(userId, type, status, null, null, null, null);
        }
    }

    public UUID userId() {
        return this.account != null ? this.account.userId() : null;
    }

    public String type() {
        return this.account != null ? this.account.type() : null;
    }

    public String status() {
        return this.account != null ? this.account.status() : null;
    }

    public BigDecimal balance() {
        return this.account != null ? this.account.balance() : null;
    }

    public BigDecimal availableBalance() {
        if (this.account == null) {
            return null;
        }
        if (this.account.availableBalance() != null) {
            return this.account.availableBalance();
        }
        return this.account.balance();
    }

    public BigDecimal dailyTransferLimit() {
        return this.account != null ? this.account.dailyTransferLimit() : null;
    }
}
