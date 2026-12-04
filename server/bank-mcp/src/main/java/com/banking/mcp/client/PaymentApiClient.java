package com.banking.mcp.client;

import com.banking.mcp.dto.PaymentOrderResponseDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * Read-only declarative HTTP client for Payment Service.
 */
@HttpExchange("/api/payments")
public interface PaymentApiClient {

    @GetExchange("/{orderReference}")
    PaymentOrderResponseDto getPaymentOrder(@PathVariable("orderReference") String orderReference);
}
