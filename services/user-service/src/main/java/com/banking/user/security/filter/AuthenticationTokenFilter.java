package com.banking.user.security.filter;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.user.model.UserDetail;
import com.banking.user.security.endpoints.PublicEndpointProvider;
import com.banking.user.security.service.ExtractClaim;
import com.banking.user.security.service.ResolveAccessToken;
import com.banking.user.service.UserDetailService;
import com.banking.user.store.TokenBlacklist;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
@NullMarked
public class AuthenticationTokenFilter extends OncePerRequestFilter {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final ExtractClaim extractClaim;
    private final PublicEndpointProvider publicEndpointProvider;
    private final UserDetailService userDetailService;
    private final ResolveAccessToken resolveAccessToken;
    private final TokenBlacklist tokenBlacklist;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}")
    private String internalSecret;

    public static void unauthorized(final HttpServletRequest request, final HttpServletResponse response, final String message) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", 401);
        body.put("error", "Unauthorized");
        body.put("message", message);
        body.put("path", request.getRequestURI());

        MAPPER.writeValue(response.getOutputStream(), body);
    }

    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        final String path = request.getRequestURI();
        final boolean publicEndpoint = Arrays.stream(publicEndpointProvider.publicEndpoints())
                .anyMatch(pattern -> pathMatcher.match(pattern, path));
        if (publicEndpoint) {
            log.trace("Skipping authentication filter for public endpoint: {}", path);
        }
        return publicEndpoint;
    }

    /**
     * If Token is Valid then authentication Object is set in Security Context holder where it holds status where client is authenticated or unauthenticated
     */
    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response, final FilterChain filterChain) throws IOException {
        log.debug("Processing authentication for request: {} {}",
                request.getMethod(), request.getRequestURI());
        try {
            final String accessToken = resolveAccessToken.getAccessTokenFromRequest(request);
            if (accessToken == null || accessToken.isBlank()) {
                if (hasValidInternalSecret(request.getHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER))) {
                    authenticateInternalService(request);
                    log.debug("[AuthFilter:InternalSecretAuthenticated] path={}", request.getRequestURI());
                } else {
                    log.debug("No access token found for request: {}", request.getRequestURI());
                }
                filterChain.doFilter(request, response);
                return;
            }
            final Authentication existingAuthentication = SecurityContextHolder.getContext().getAuthentication();
            if (existingAuthentication != null && existingAuthentication.isAuthenticated()) {
                log.debug("Request already authenticated: {}", request.getRequestURI());
                filterChain.doFilter(request, response);
                return;
            }
            if (tokenBlacklist.isBlacklisted(accessToken)) {
                log.warn("Authentication rejected: token has been revoked, request: {}", request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "Token has been revoked.");
                return;
            }
            final Claims claims = extractClaim.validateAndParseToken(accessToken);
            log.trace("Access token successfully validated for request: {}", request.getRequestURI());
            if (!extractClaim.isAccessToken(claims)) {
                log.warn("Authentication rejected: token is not an access token, request: {}",
                        request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "Invalid access token.");
                return;
            }
            final UUID userId = extractClaim.getUserIdFromAccessToken(claims);
            if (userId == null) {
                log.warn("Authentication rejected: access token has no valid userId subject, request: {}",
                        request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "Invalid access token.");
                return;
            }
            final String username = extractClaim.getUsernameFromAccessToken(claims);
            if (username == null || username.isBlank()) {
                log.warn("Authentication rejected: access token has no username, request: {}",
                        request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "Invalid access token.");
                return;
            }
            final UserDetails details = userDetailService.loadUserByUsername(username);
            if (details instanceof UserDetail userDetail && !userId.equals(userDetail.id())) {
                log.warn("Authentication rejected: token userId mismatch, request: {}", request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "Invalid access token.");
                return;
            }
            if (!isUserEligibleForAuthentication(details)) {
                log.warn("Authentication rejected: user account is not eligible, username: {}, request: {}",
                        username, request.getRequestURI());
                SecurityContextHolder.clearContext();
                unauthorized(request, response, "User account is not eligible for authentication.");
                return;
            }
            authenticate(request, details);
            log.info("User authenticated successfully, username: {}, request: {}",
                    username, request.getRequestURI());
            filterChain.doFilter(request, response);
        } catch (UsernameNotFoundException e) {
            SecurityContextHolder.clearContext();
            log.warn("Authentication rejected: user not found, request: {}", request.getRequestURI());
            unauthorized(request, response, "Invalid authentication token.");
        } catch (JwtException e) {
            SecurityContextHolder.clearContext();
            log.warn("Authentication rejected: invalid or expired token, request: {}", request.getRequestURI());
            unauthorized(request, response, "Invalid or expired access token.");
        } catch (Exception e) {
            SecurityContextHolder.clearContext();
            log.error("Unexpected authentication error, request: {}, message: {}",
                    request.getRequestURI(), e.getMessage(), e);
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Authentication failed.");
        }
    }

    private boolean isUserEligibleForAuthentication(final UserDetails userDetails) {
        return userDetails.isEnabled()
                && userDetails.isAccountNonExpired()
                && userDetails.isAccountNonLocked()
                && userDetails.isCredentialsNonExpired();
    }

    private void authenticate(final HttpServletRequest request, final UserDetails details) {
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(
                        details, null, details.getAuthorities()
                );
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private boolean hasValidInternalSecret(final String providedSecret) {
        if (internalSecret == null || internalSecret.isBlank() || providedSecret == null || providedSecret.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                internalSecret.strip().getBytes(StandardCharsets.UTF_8),
                providedSecret.strip().getBytes(StandardCharsets.UTF_8)
        );
    }

    private void authenticateInternalService(final HttpServletRequest request) {
        final UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(
                        "internal-service", null,
                        List.of(new SimpleGrantedAuthority(ServiceTokenConstants.INTERNAL_SERVICE_ROLE))
                );
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
