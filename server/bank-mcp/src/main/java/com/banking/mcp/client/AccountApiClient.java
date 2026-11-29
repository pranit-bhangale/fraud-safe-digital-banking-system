package com.banking.mcp.client;

import com.banking.mcp.dto.AccountDetailDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * Read-only declarative HTTP client for Account Service.
 */
@HttpExchange("/api/accounts")
public interface AccountApiClient {

    @GetExchange("/{accountNo}")
    AccountDetailDto getAccountDetail(
            @PathVariable("accountNo") String accountNo,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    );
}
