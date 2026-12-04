package com.banking.mcp.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Authenticates incoming {@code /mcp} calls using the caller's single RS256
 * {@code Authorization: Bearer <jwt>} verified against {@code public_key.pem}
 * (no separate service JWT required), preserving the user token for downstream IDOR checks.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class McpServiceAuthFilter extends OncePerRequestFilter {

    private final ServiceTokenVerifier serviceTokenVerifier;

    @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}")
    private String internalSecret;

    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        final String uri = request.getRequestURI();
        return uri == null || !uri.startsWith("/mcp");
    }

    @Override
    protected void doFilterInternal(
            final HttpServletRequest request,
            final @NonNull HttpServletResponse response,
            final @NonNull FilterChain filterChain) throws ServletException, IOException {
        final String authHeader = request.getHeader(ServiceTokenConstants.AUTHORIZATION_HEADER);
        final String legacyServiceHeader = request.getHeader(ServiceTokenConstants.SERVICE_TOKEN_HEADER);
        final String providedSecret = request.getHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER);

        final boolean validJwt = serviceTokenVerifier.isValidJwtHeader(authHeader)
                || serviceTokenVerifier.isValidJwtHeader(legacyServiceHeader);
        final boolean validSecret = ServiceTokenVerifier.isValidInternalSecret(providedSecret, this.internalSecret);

        if (!validJwt && !validSecret) {
            log.warn("[McpAuth:Denied] method={}, path={}, reason=invalid_or_missing_jwt",
                    request.getMethod(), request.getRequestURI());
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Valid Bearer JWT is required for MCP access\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
