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
            // Auth endpoints - EXACT paths only (API version passed via X-API-Version header)
            "/api/auth/login",
            "/api/auth/register",
            // Fallback endpoints for circuit breakers
            "/fallback/**",
            // Actuator endpoints
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            // OpenAPI documentation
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
