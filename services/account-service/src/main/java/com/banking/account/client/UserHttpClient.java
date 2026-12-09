package com.banking.account.client;

import com.banking.account.dto.AccountDetail;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.UUID;

/**
 * Declarative {@code @HttpExchange} contract for {@code user-service} internal user APIs.
 */
@HttpExchange("/internal/users")
public interface UserHttpClient {

    @GetExchange("/{userId}/exists")
    boolean existsByUserId(@PathVariable("userId") UUID userId);

    @GetExchange("/{userId}")
    AccountDetail.UserInformation getUserById(@PathVariable("userId") UUID userId);
}
