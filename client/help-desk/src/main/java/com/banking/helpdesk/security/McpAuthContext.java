package com.banking.helpdesk.security;

import com.banking.security.helper.SecurityContext;
import com.banking.security.service.ServiceTokenConstants;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Thread-scoped holder and resolver for propagating the logged-in user's Bearer JWT
 * across Spring AI tool callbacks and MCP transport customizers without leaking ThreadLocal state.
 */
public final class McpAuthContext {

    public static final String TOOL_CONTEXT_AUTH_KEY = "bankingAuthorization";
    private static final String ANONYMOUS_USER = "anonymous";
    private static final ThreadLocal<String> AUTHORIZATION_HOLDER = new ThreadLocal<>();

    private McpAuthContext() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Executes {@code action} with {@code authorization} bound to the current thread,
     * always restoring or clearing the ThreadLocal in a {@code finally} block.
     */
    public static <T> T runWithAuthorization(final String authorization, final Supplier<T> action) {
        if (authorization == null || authorization.isBlank()) {
            return action.get();
        }
        final String previous = AUTHORIZATION_HOLDER.get();
        AUTHORIZATION_HOLDER.set(authorization);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                AUTHORIZATION_HOLDER.remove();
            } else {
                AUTHORIZATION_HOLDER.set(previous);
            }
        }
    }

    /**
     * Resolves the active user's {@code Authorization: Bearer ...} header value from:
     * 1) explicit tool-execution ThreadLocal binding,
     * 2) servlet {@link RequestContextHolder}, or
     * 3) Spring Security {@link JwtAuthenticationToken}.
     */
    public static String resolveCurrentAuthorization() {
        final String bound = AUTHORIZATION_HOLDER.get();
        if (bound != null && !bound.isBlank()) {
            return bound;
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            final HttpServletRequest request = attributes.getRequest();
            final String header = request.getHeader(ServiceTokenConstants.AUTHORIZATION_HEADER);
            if (header != null && !header.isBlank()) {
                return header;
            }
        }
        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            final Jwt jwt = jwtAuth.getToken();
            if (jwt != null && jwt.getTokenValue() != null && !jwt.getTokenValue().isBlank()) {
                return ServiceTokenConstants.BEARER_PREFIX + jwt.getTokenValue();
            }
        }
        return null;
    }

    /**
     * Resolves a stable identifier for the authenticated user to isolate caches and sessions.
     */
    public static String resolveCurrentUserKey() {
        final UUID userId = SecurityContext.getUserIdFromSecurityContext();
        if (userId != null) {
            return userId.toString();
        }
        final String username = SecurityContext.getUsernameFromSecurityContext();
        return (username != null && !username.isBlank()) ? username : ANONYMOUS_USER;
    }
}
