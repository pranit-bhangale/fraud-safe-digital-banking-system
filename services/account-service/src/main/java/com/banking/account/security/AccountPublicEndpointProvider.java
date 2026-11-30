package com.banking.account.security;

import com.banking.security.endpoints.PublicEndpointProvider;
import org.springframework.stereotype.Component;

/**
 * Account service public endpoints.
 * No public endpoints by default - all account operations require authentication.
 * Actuator and API docs are handled by library defaults.
 */
@Component
public class AccountPublicEndpointProvider implements PublicEndpointProvider {

    @Override
    public String[] publicEndpoints() {
        return new String[0]; // No public endpoints - all require valid JWT
    }
}
