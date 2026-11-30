package com.banking.gateway.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@Getter
@ResponseStatus(HttpStatus.BAD_GATEWAY)
public class GatewayRoutingException extends RuntimeException {

    private final String routeId;

    public GatewayRoutingException(String routeId, String message) {
        super(message);
        this.routeId = routeId;
    }

}
