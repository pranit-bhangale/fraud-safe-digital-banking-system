package com.banking.transaction.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;

import java.util.UUID;

/**
 * Minimal account projection received from account-service.
 */
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record AccountDto(AccountInformationDto account) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountInformationDto(UUID userId, String status) {
    }

    public UUID userId() {
        return this.account != null ? this.account.userId() : null;
    }

    public String status() {
        return this.account != null ? this.account.status() : null;
    }
}
