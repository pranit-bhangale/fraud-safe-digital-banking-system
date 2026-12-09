package com.banking.gateway.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@Getter
@ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
public class RateLimitExceededException extends RuntimeException {

    private final String clientKey;

    public RateLimitExceededException(String clientKey, String message) {
        super(message);
        this.clientKey = clientKey;
    }

}
