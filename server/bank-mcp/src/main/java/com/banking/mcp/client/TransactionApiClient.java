package com.banking.mcp.client;

import com.banking.mcp.dto.TransactionResponseDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.UUID;

/**
 * Read-only declarative HTTP client for Transaction Service.
 */
@HttpExchange("/api/transactions")
public interface TransactionApiClient {

    @GetExchange("/{referenceNo}")
    TransactionResponseDto getTransactionByReference(@PathVariable("referenceNo") String referenceNo);

    @GetExchange("/id/{id}")
    TransactionResponseDto getTransactionById(@PathVariable("id") UUID id);
}
