package com.banking.helpdesk.security;

import com.banking.security.endpoints.PublicEndpointProvider;
import org.springframework.stereotype.Component;

/**
 * Exposes only lightweight liveness/health probes while requiring RS256 Bearer authentication
 * on all AI agent and MCP client endpoints.
 */
@Component
public class HelpDeskPublicEndpointProvider implements PublicEndpointProvider {

    private static final String[] PUBLIC_ENDPOINTS = {
            "/api/agent/health"
    };

    @Override
    public String[] publicEndpoints() {
        return PUBLIC_ENDPOINTS;
    }
}
