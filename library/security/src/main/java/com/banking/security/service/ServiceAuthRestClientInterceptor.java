package com.banking.security.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;

/**
 * {@link ClientHttpRequestInterceptor} for Spring {@code RestClient} / {@code @HttpExchange}
 * inter-service calls. Forwards the caller's single RS256 user {@code Authorization} Bearer JWT
 * (no second JWT issued) and attaches {@code X-Internal-Secret} for trusted internal calls
 * (such as background Saga execution) when configured.
 */
@Slf4j
public class ServiceAuthRestClientInterceptor implements ClientHttpRequestInterceptor {

    private final String internalSecret;

    public ServiceAuthRestClientInterceptor() {
        this.internalSecret = "";
    }

    public ServiceAuthRestClientInterceptor(final String internalSecret) {
        this.internalSecret = internalSecret != null ? internalSecret.strip() : "";
    }

    public static String resolveInboundAuthorization() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            final HttpServletRequest servletRequest = attributes.getRequest();
            final String authorization = servletRequest.getHeader(ServiceTokenConstants.AUTHORIZATION_HEADER);
            if (authorization != null && !authorization.isBlank()) {
                return authorization;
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

    @Override
    public @NullMarked ClientHttpResponse intercept(
            final HttpRequest request,
            final byte[] body,
            final ClientHttpRequestExecution execution) throws IOException {
        final HttpHeaders headers = request.getHeaders();
        final String inboundAuth = resolveInboundAuthorization();
        if (inboundAuth != null && !headers.containsHeader(ServiceTokenConstants.AUTHORIZATION_HEADER)) {
            headers.set(ServiceTokenConstants.AUTHORIZATION_HEADER, inboundAuth);
        }
        if (!this.internalSecret.isBlank() && !headers.containsHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER)) {
            headers.set(ServiceTokenConstants.INTERNAL_SECRET_HEADER, this.internalSecret);
        }
        if (!headers.containsHeader(ServiceTokenConstants.API_VERSION_HEADER)) {
            headers.set(ServiceTokenConstants.API_VERSION_HEADER, ServiceTokenConstants.DEFAULT_API_VERSION);
        }
        return execution.execute(request, body);
    }
}
