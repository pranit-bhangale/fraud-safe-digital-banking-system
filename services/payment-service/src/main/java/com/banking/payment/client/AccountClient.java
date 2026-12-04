package com.banking.payment.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Declarative {@code @HttpExchange} client for inter-service calls to {@code account-service}.
 */
@HttpExchange("/api/accounts")
public interface AccountClient {

    @GetExchange("/{accountNo}")
    AccountDto getAccount(@PathVariable("accountNo") Long accountNo);

    @PostExchange("/{accountNo}/balance/debit")
    BalanceOperationResponse debitBalance(
            @PathVariable("accountNo") Long accountNo,
            @RequestBody BalanceOperationRequest request
    );
}
