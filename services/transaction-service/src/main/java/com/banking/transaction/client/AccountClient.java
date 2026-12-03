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
    AccountDto getAccount(@PathVariable("accountNo") Long accountNo);

    @GetExchange("/{accountNo}/status")
    AccountDto.AccountInformationDto getAccountStatus(@PathVariable("accountNo") Long accountNo);

    @PostExchange("/{accountNo}/balance/reserve")
    BalanceOperationResponse reserveBalance(
            @PathVariable("accountNo") Long accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostExchange("/{accountNo}/balance/release")
    BalanceOperationResponse releaseBalance(
            @PathVariable("accountNo") Long accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostExchange("/{accountNo}/balance/debit")
    BalanceOperationResponse debitBalance(
            @PathVariable("accountNo") Long accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostExchange("/{accountNo}/balance/credit")
    BalanceOperationResponse creditBalance(
            @PathVariable("accountNo") Long accountNo,
            @RequestBody BalanceOperationRequest request
    );
}
