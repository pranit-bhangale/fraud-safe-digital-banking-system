package com.banking.payment.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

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
