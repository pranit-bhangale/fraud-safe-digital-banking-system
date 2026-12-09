package com.banking.payment.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.BAD_REQUEST)
public class InvalidPaymentOrderException extends RuntimeException {

    public InvalidPaymentOrderException(String message) {
        super(message);
    }
}
