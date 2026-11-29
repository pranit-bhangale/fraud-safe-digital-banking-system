package com.banking.transaction.client;

import com.banking.transaction.config.FeignClientConfiguration;
import com.banking.transaction.dto.BalanceOperationRequest;
import com.banking.transaction.dto.BalanceOperationResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Feign client for declarative inter-service communication with account-service.
 */
@FeignClient(
        name = "account-service",
        url = "${account.service.url:http://localhost:8082}",
        configuration = FeignClientConfiguration.class
)
public interface AccountClient {

    @GetMapping("/api/accounts/{accountNo}")
    AccountDto getAccount(@PathVariable("accountNo") String accountNo);

    @PostMapping("/api/accounts/{accountNo}/balance/reserve")
    BalanceOperationResponse reserveBalance(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostMapping("/api/accounts/{accountNo}/balance/release")
    BalanceOperationResponse releaseReservation(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostMapping("/api/accounts/{accountNo}/balance/debit")
    BalanceOperationResponse debitBalance(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );

    @PostMapping("/api/accounts/{accountNo}/balance/credit")
    BalanceOperationResponse creditBalance(
            @PathVariable("accountNo") String accountNo,
            @RequestBody BalanceOperationRequest request
    );
}
