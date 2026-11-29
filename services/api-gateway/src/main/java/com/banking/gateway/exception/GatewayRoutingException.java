package com.banking.gateway.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.BAD_GATEWAY)
public class GatewayRoutingException extends RuntimeException {

    private final String routeId;

    public GatewayRoutingException(String routeId, String message) {
        super(message);
        this.routeId = routeId;
    }

    public String getRouteId() {
        return routeId;
    }
}
