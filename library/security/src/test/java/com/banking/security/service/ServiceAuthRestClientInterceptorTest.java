package com.banking.security.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceAuthRestClientInterceptorTest {

    @AfterEach
    void cleanup() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void forwardsCustomerAuthorizationAndSignsServiceHeaderOnServletThread() throws Exception {
        final var provider = new ServiceTokenProvider(
                "transaction-service", "classpath:key/service_private_key.pem", 60L);
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");
        final var interceptor = new ServiceAuthRestClientInterceptor(provider);

        final MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader(HttpHeaders.AUTHORIZATION, "Bearer customer-user-jwt");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));

        final HttpRequest outbound = new MockClientHttpRequest(HttpMethod.GET, URI.create("http://account-service/api/accounts/ACC-1"));
        final ClientHttpRequestExecution execution = (req, body) -> new MockClientHttpResponse(new byte[0], 200);

        try (ClientHttpResponse ignored = interceptor.intercept(outbound, new byte[0], execution)) {
            assertThat(outbound.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer customer-user-jwt");
            assertThat(outbound.getHeaders().getFirst(ServiceTokenConstants.API_VERSION_HEADER)).isEqualTo("v1");
            assertThat(verifier.isValidServiceHeader(outbound.getHeaders().getFirst(ServiceTokenConstants.SERVICE_TOKEN_HEADER))).isTrue();
        }
    }

    @Test
    void attachesServiceJwtFallbackWhenNoRequestAttributesExistOnAsyncThread() throws Exception {
        final var provider = new ServiceTokenProvider(
                "transaction-service", "classpath:key/service_private_key.pem", 60L);
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");
        final var interceptor = new ServiceAuthRestClientInterceptor(provider);

        RequestContextHolder.resetRequestAttributes();

        final HttpRequest outbound = new MockClientHttpRequest(HttpMethod.POST, URI.create("http://account-service/api/accounts/ACC-1/balance/debit"));
        final ClientHttpRequestExecution execution = (req, body) -> new MockClientHttpResponse(new byte[0], 200);

        try (ClientHttpResponse ignored = interceptor.intercept(outbound, new byte[0], execution)) {
            final String authHeader = outbound.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            final String serviceHeader = outbound.getHeaders().getFirst(ServiceTokenConstants.SERVICE_TOKEN_HEADER);
            assertThat(verifier.verify(authHeader)).isPresent();
            assertThat(verifier.verify(serviceHeader)).isPresent();
        }
    }
}
