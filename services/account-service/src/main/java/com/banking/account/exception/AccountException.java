package com.banking.account.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class AccountException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public AccountException(String message) {
        this(message, HttpStatus.BAD_REQUEST, "TRANSACTION_ERROR");
    }

    public AccountException(String message, HttpStatus status, String errorCode) {
        this(message, null, status, errorCode);
    }

    public AccountException(String message, Throwable cause, HttpStatus status, String errorCode) {
        super(message, cause);
        this.status = status;
        this.errorCode = errorCode;
    }
}
