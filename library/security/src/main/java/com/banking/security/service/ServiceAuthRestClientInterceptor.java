package com.banking.security.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
 * request, falls back to a signed service JWT on async/Kafka/background threads, and always
 * attaches {@code X-Service-Token} for cryptographic service verification.
 */
@Slf4j
@RequiredArgsConstructor
public class ServiceAuthRestClientInterceptor implements ClientHttpRequestInterceptor {

    private final ServiceTokenProvider serviceTokenProvider;

    @Override
    public ClientHttpResponse intercept(
            final HttpRequest request,
            final byte[] body,
            final ClientHttpRequestExecution execution) throws IOException {
        final HttpHeaders headers = request.getHeaders();
        final String serviceBearer = ServiceTokenConstants.BEARER_PREFIX + serviceTokenProvider.getServiceToken();

        // Always attach cryptographically signed service identity for downstream internal trust checks
        headers.set(ServiceTokenConstants.SERVICE_TOKEN_HEADER, serviceBearer);
        if (!headers.containsHeader(ServiceTokenConstants.API_VERSION_HEADER)) {
            headers.set(ServiceTokenConstants.API_VERSION_HEADER, ServiceTokenConstants.DEFAULT_API_VERSION);
        }

        // Preserve user Authorization header if not already set; otherwise fall back to service JWT
        if (!headers.containsHeader(ServiceTokenConstants.AUTHORIZATION_HEADER)) {
            final String inboundAuth = resolveInboundAuthorization();
            if (inboundAuth != null) {
                headers.set(ServiceTokenConstants.AUTHORIZATION_HEADER, inboundAuth);
            } else {
                headers.set(ServiceTokenConstants.AUTHORIZATION_HEADER, serviceBearer);
                log.trace("[ServiceAuthInterceptor] Attaching service JWT fallback for {} {}",
                        request.getMethod(), request.getURI().getPath());
            }
        }

        return execution.execute(request, body);
    }

    private static String resolveInboundAuthorization() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        final HttpServletRequest servletRequest = attributes.getRequest();
        final String authorization = servletRequest.getHeader(ServiceTokenConstants.AUTHORIZATION_HEADER);
        return (authorization != null && !authorization.isBlank()) ? authorization : null;
    }
}
