package com.banking.security.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;

/**
 * {@link ClientHttpRequestInterceptor} for Spring {@code RestClient} / {@code @HttpExchange}
 * inter-service calls. Forwards the caller's Bearer JWT when executing inside an active HTTP
 * request, and always attaches {@code X-Service-Token} for cryptographic service verification.
 */
@Slf4j
@RequiredArgsConstructor
public class ServiceAuthRestClientInterceptor implements ClientHttpRequestInterceptor {

    private static String resolveInboundAuthorization() {
        if (!(RequestContextHolder.getRequestAttributes()
                instanceof ServletRequestAttributes attributes)) return null;
        final HttpServletRequest servletRequest = attributes.getRequest();
        final String authorization = servletRequest.getHeader(ServiceTokenConstants.AUTHORIZATION_HEADER);
        return (authorization != null && !authorization.isBlank()) ? authorization : null;
    }

    @Override
    public @NullMarked ClientHttpResponse intercept(
            final HttpRequest request,
            final byte[] body,
            final ClientHttpRequestExecution execution) throws IOException {
        final HttpHeaders headers = request.getHeaders();
        final String inboundAuth = resolveInboundAuthorization();
        if (inboundAuth != null) headers.set(ServiceTokenConstants.AUTHORIZATION_HEADER, inboundAuth);
        headers.set(ServiceTokenConstants.SERVICE_TOKEN_HEADER, ServiceTokenConstants.BEARER_PREFIX);
        if (!headers.containsHeader(ServiceTokenConstants.API_VERSION_HEADER)) {
            headers.set(ServiceTokenConstants.API_VERSION_HEADER, ServiceTokenConstants.DEFAULT_API_VERSION);
        }
        return execution.execute(request, body);
    }
}