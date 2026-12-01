package com.banking.security.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * Shared factory for creating {@code @HttpExchange} declarative REST clients backed by
 * JDK {@link HttpClient} and {@link RestClient}, with automatic classpath service-JWT propagation
 * and deterministic shutdown cleanup to prevent connection/thread leaks.
 */
@Slf4j
public class ServiceHttpClientFactory implements DisposableBean {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(5);

    private final ServiceAuthRestClientInterceptor authInterceptor;
    private final HttpClient httpClient;
    private final JdkClientHttpRequestFactory requestFactory;

    public ServiceHttpClientFactory(final ServiceAuthRestClientInterceptor authInterceptor) {
        this.authInterceptor = Objects.requireNonNull(authInterceptor, "authInterceptor must not be null");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .build();
        this.requestFactory = new JdkClientHttpRequestFactory(this.httpClient);
        this.requestFactory.setReadTimeout(DEFAULT_READ_TIMEOUT);
    }

    /**
     * Builds an {@code @HttpExchange} proxy targeting {@code baseUrl}.
     * Supports {@code lb://<service-id>} URLs when a load-balancer interceptor is provided.
     *
     * @param baseUrl           target base URL (e.g. {@code http://localhost:8082} or {@code lb://account-service})
     * @param clientType        annotated {@code @HttpExchange} interface class
     * @param extraInterceptors optional additional interceptors (e.g. Eureka {@code LoadBalancerInterceptor})
     * @param <T>               client interface type
     * @return proxy instance ready for dependency injection
     */
    public <T> T createClient(
            final String baseUrl,
            final Class<T> clientType,
            final ClientHttpRequestInterceptor... extraInterceptors) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl must not be blank for client: " + clientType.getSimpleName());
        }
        Objects.requireNonNull(clientType, "clientType must not be null");

        final boolean usesLoadBalancer = baseUrl.startsWith("lb://");
        final String effectiveUrl = usesLoadBalancer ? "http://" + baseUrl.substring(5) : baseUrl;

        final RestClient.Builder builder = RestClient.builder()
                .baseUrl(effectiveUrl)
                .requestFactory(this.requestFactory)
                .requestInterceptor(this.authInterceptor);

        if (extraInterceptors != null) {
            for (final ClientHttpRequestInterceptor extra : extraInterceptors) {
                if (extra != null) {
                    builder.requestInterceptor(extra);
                }
            }
        }

        final RestClient restClient = builder.build();
        log.info("[ServiceHttpClientFactory:Created] client={}, targetUrl={}, loadBalanced={}",
                clientType.getSimpleName(), effectiveUrl, usesLoadBalancer);
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(clientType);
    }

    @Override
    public void destroy() {
        this.httpClient.close();
        log.info("[ServiceHttpClientFactory:Shutdown] Shared HttpClient closed cleanly");
    }
}
