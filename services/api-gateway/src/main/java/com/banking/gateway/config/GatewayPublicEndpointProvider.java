package com.banking.gateway.config;

import com.banking.security.endpoints.PublicEndpointProvider;
import org.springframework.context.annotation.Configuration;

/**
 * Declares public endpoints that bypass OAuth2 JWT validation at the edge gateway.
 * All other routes traversing the gateway strictly enforce valid bearer tokens.
 */
@Configuration
public class GatewayPublicEndpointProvider implements PublicEndpointProvider {

    private static final String[] PUBLIC_ENDPOINTS = {
            "/api/auth/**",
            "/api/v1/auth/**",
            "/api/webhooks/**",
            "/api/v1/webhooks/**",
            "/fallback/**",
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui/**",
            "/swagger-ui.html"
    };

    @Override
    public String[] publicEndpoints() {
        return PUBLIC_ENDPOINTS;
    }
}
