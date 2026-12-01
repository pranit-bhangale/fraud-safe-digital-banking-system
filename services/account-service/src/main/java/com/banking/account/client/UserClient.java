package com.banking.account.client;

import com.banking.account.dto.AccountDetail;
import com.banking.account.exception.AccountException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.util.UUID;

/**
 * Resilient client adapter for {@code user-service} backed by {@link UserHttpClient}.
 * Executes synchronously on the caller's thread so request authentication context is preserved.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserClient {

    private final UserHttpClient userHttpClient;

    @CircuitBreaker(name = "userService", fallbackMethod = "existsByUserIdFallback")
    @Retry(name = "userService")
    public boolean existsByUserId(final UUID userId) {
        return userHttpClient.existsByUserId(userId);
    }

    @CircuitBreaker(name = "userService", fallbackMethod = "getUserByIdFallback")
    @Retry(name = "userService")
    public AccountDetail.UserInformation getUserById(final UUID userId) {
        try {
            return userHttpClient.getUserById(userId);
        } catch (HttpClientErrorException.NotFound ex) {
            log.debug("[UserClient:NotFound] userId={}", userId);
            return null;
        }
    }

    private boolean existsByUserIdFallback(final UUID userId, final Exception ex) {
        log.error("[UserClient:Fallback] existsByUserId unavailable: userId={}, error={}", userId, ex.getMessage());
        throw new AccountException("User service unavailable while verifying user: " + userId,
                HttpStatus.SERVICE_UNAVAILABLE, "USER_SERVICE_UNAVAILABLE");
    }

    private AccountDetail.UserInformation getUserByIdFallback(final UUID userId, final Exception ex) {
        log.warn("[UserClient:Fallback] getUserById degraded: userId={}, error={}", userId, ex.getMessage());
        return null;
    }
}
