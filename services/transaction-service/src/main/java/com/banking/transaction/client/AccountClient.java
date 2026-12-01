package com.banking.transaction.client;

import com.banking.transaction.dto.BalanceOperationRequest;
import com.banking.transaction.dto.BalanceOperationResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Declarative {@code @HttpExchange} client for inter-service communication with {@code account-service}.
 */
@HttpExchange("/api/accounts")
public interface AccountClient {

    @GetExchange("/{accountNo}")
    AccountDto getAccount(@PathVariable("accountNo") String accountNo);

    @PostExchange("/{accountNo}/balance/debit")
    BalanceOperationResponse debitBalance(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostExchange("/{accountNo}/balance/credit")
    BalanceOperationResponse creditBalance(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );
}
