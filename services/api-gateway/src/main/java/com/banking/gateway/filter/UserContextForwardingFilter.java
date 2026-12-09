package com.banking.gateway.filter;

import com.banking.security.service.ServiceTokenConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Spring MVC Filter that extracts user context from validated JWT and forwards it as headers
 * to downstream services via request attributes.
 * This allows services to access gateway-validated identity via request attributes.
 *
 * Request attributes added:
 * - X-User-Id: User ID from JWT subject
 * - X-User-Name: Username from JWT
 * - X-User-Roles: Comma-separated roles (ROLE_* authorities)
 * - X-User-Permissions: Comma-separated permissions
 * - X-User-Authorities: All authorities (roles + permissions)
 *
 * Note: For actual header forwarding to downstream services, the gateway routes
 * should be configured with appropriate filters. This filter makes the data
 * available in the request for any custom routing logic.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class UserContextForwardingFilter extends OncePerRequestFilter {

    private static final String USER_ID_ATTR = "X-User-Id";
    private static final String USER_NAME_ATTR = "X-User-Name";
    private static final String USER_ROLES_ATTR = "X-User-Roles";
    private static final String USER_PERMISSIONS_ATTR = "X-User-Permissions";
    private static final String USER_AUTHORITIES_ATTR = "X-User-Authorities";
    private static final Set<String> STRIPPED_HEADERS = Set.of(
            "x-internal-service",
            "x-internal-secret",
            ServiceTokenConstants.SERVICE_TOKEN_HEADER.toLowerCase(),
            "x-user-id",
            "x-user-name",
            "x-user-roles",
            "x-user-permissions",
            "x-user-authorities"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        HttpServletRequest sanitizedRequest = new HeaderSanitizingRequestWrapper(request, STRIPPED_HEADERS);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            addUserAttributes(sanitizedRequest, jwt);
            log.debug("Added user context attributes for: {}", jwt.getSubject());
        } else {
            log.trace("No JWT authentication in context for: {}", request.getRequestURI());
        }

        filterChain.doFilter(sanitizedRequest, response);
    }

    private static final class HeaderSanitizingRequestWrapper extends HttpServletRequestWrapper {
        private final Set<String> blockedHeaders;

        private HeaderSanitizingRequestWrapper(HttpServletRequest request, Set<String> blockedHeaders) {
            super(request);
            this.blockedHeaders = blockedHeaders;
        }

        @Override
        public String getHeader(String name) {
            if (name != null && blockedHeaders.contains(name.toLowerCase())) {
                return null;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (name != null && blockedHeaders.contains(name.toLowerCase())) {
                return Collections.emptyEnumeration();
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> filtered = Collections.list(super.getHeaderNames()).stream()
                    .filter(name -> name != null && !blockedHeaders.contains(name.toLowerCase()))
                    .toList();
            return Collections.enumeration(filtered);
        }
    }

    private void addUserAttributes(HttpServletRequest request, Jwt jwt) {
        // User ID (subject)
        request.setAttribute(USER_ID_ATTR, jwt.getSubject());

        // Username
        String username = jwt.getClaimAsString("preferred_username");
        if (username == null) {
            username = jwt.getClaimAsString("username");
        }
        if (username != null) {
            request.setAttribute(USER_NAME_ATTR, username);
        }

        // Roles (from "roles" claim)
        Collection<String> roles = jwt.getClaimAsStringList("roles");
        if (roles != null && !roles.isEmpty()) {
            String rolesHeader = roles.stream()
                    .filter(r -> r != null && !r.isBlank())
                    .collect(Collectors.joining(","));
            if (!rolesHeader.isEmpty()) {
                request.setAttribute(USER_ROLES_ATTR, rolesHeader);
            }
        }

        // Permissions (from "permissions" claim)
        Collection<String> permissions = jwt.getClaimAsStringList("permissions");
        if (permissions != null && !permissions.isEmpty()) {
            String permsHeader = permissions.stream()
                    .filter(p -> p != null && !p.isBlank())
                    .collect(Collectors.joining(","));
            if (!permsHeader.isEmpty()) {
                request.setAttribute(USER_PERMISSIONS_ATTR, permsHeader);
            }
        }

        // All authorities (roles + permissions)
        List<String> allAuthorities = jwt.getClaimAsStringList("authorities");
        if (allAuthorities == null || allAuthorities.isEmpty()) {
            allAuthorities = new java.util.ArrayList<>();
            if (roles != null) {
                allAuthorities.addAll(roles.stream().filter(r -> r != null && !r.isBlank()).toList());
            }
            if (permissions != null) {
                allAuthorities.addAll(permissions.stream().filter(p -> p != null && !p.isBlank()).toList());
            }
        }
        if (!allAuthorities.isEmpty()) {
            String authHeader = allAuthorities.stream()
                    .filter(a -> a != null && !a.isBlank())
                    .collect(Collectors.joining(","));
            request.setAttribute(USER_AUTHORITIES_ATTR, authHeader);
        }
    }
}