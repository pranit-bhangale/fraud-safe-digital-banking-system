package com.banking.helpdesk.security;

import com.banking.security.endpoints.PublicEndpointProvider;
import org.springframework.stereotype.Component;

/**
 * Registers zero custom public endpoints on help-desk so all {@code /api/agent/**} and
 * {@code /api/mcp/**} endpoints strictly require RS256 Bearer JWT authentication.
 */
@Component
public class HelpDeskPublicEndpointProvider implements PublicEndpointProvider {

    private static final String[] PUBLIC_ENDPOINTS = new String[0];

    @Override
    public String[] publicEndpoints() {
        return PUBLIC_ENDPOINTS;
    }
}
