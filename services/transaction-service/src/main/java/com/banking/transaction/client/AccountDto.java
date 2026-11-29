package com.banking.transaction.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Data transfer object representing account details received from account-service.
 * Supports both nested AccountDetail structure and flat structure for seamless compatibility.
 */
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record AccountDto(
        UUID id,
        String accountNo,
        String type,
        String status,
        BigDecimal balance,
        UserInformationDto user,
        AccountInformationDto account
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserInformationDto(
            UUID userId,
            String firstName,
            String lastName,
            String email
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountInformationDto(
            UUID id,
            String accountNo,
            String type,
            String status,
            BigDecimal balance
    ) {
    }

    public String status() {
        if (this.status != null) {
            return this.status;
        }
        return this.account != null ? this.account.status() : null;
    }

    public BigDecimal balance() {
        if (this.balance != null) {
            return this.balance;
        }
        return this.account != null ? this.account.balance() : null;
    }

    public String accountNo() {
        if (this.accountNo != null) {
            return this.accountNo;
        }
        return this.account != null ? this.account.accountNo() : null;
    }

    public UUID id() {
        if (this.id != null) {
            return this.id;
        }
        return this.account != null ? this.account.id() : null;
    }

    public String type() {
        if (this.type != null) {
            return this.type;
        }
        return this.account != null ? this.account.type() : null;
    }
}
