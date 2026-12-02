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
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Authenticates incoming {@code /mcp} calls using the classpath-verified RS256
 * {@code X-Service-Token} JWT from {@code help-desk}, rejecting unauthorized callers
 * while preserving the inbound user {@code Authorization} header for downstream IDOR checks.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class McpServiceAuthFilter extends OncePerRequestFilter {

    private final ServiceTokenVerifier serviceTokenVerifier;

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
        final String serviceTokenHeader = request.getHeader(ServiceTokenConstants.SERVICE_TOKEN_HEADER);
        if (!serviceTokenVerifier.isValidServiceHeader(serviceTokenHeader)) {
            log.warn("[McpServiceAuth:Denied] method={}, path={}, reason=invalid_or_missing_service_token",
                    request.getMethod(), request.getRequestURI());
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Valid X-Service-Token is required for MCP access\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
