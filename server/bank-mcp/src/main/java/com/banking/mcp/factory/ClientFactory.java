package com.banking.mcp.factory;

import com.banking.mcp.exception.BackendException;
import com.banking.mcp.properties.BackendProperties;
import com.banking.security.service.ServiceAuthRestClientInterceptor;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Creates declarative HTTP clients for backend services.
 *
 * <p>Configuration is read strictly from {@code backend.clients.<name>.*} (see
 * {@link BackendProperties}). There are no built-in URLs, timeouts or pool sizes: a client
 * that is not configured fails fast with {@link IllegalStateException}.
 *
 * <p>Every call to {@link #create} builds its own connection pool. The pools are closed when
 * the application context shuts down.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ClientFactory {

    private final RestClient.Builder restClientBuilder;
    private final BackendProperties properties;
    private final ServiceAuthRestClientInterceptor serviceAuthInterceptor;
    private final List<CloseableHttpClient> httpClients = new CopyOnWriteArrayList<>();

    private static CloseableHttpClient buildHttpClient(BackendProperties.ClientConfig cfg) {
        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setMaxConnTotal(cfg.maxConnections())
                .setMaxConnPerRoute(cfg.maxPerRoute())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(cfg.connectTimeout()))
                        .setSocketTimeout(Timeout.of(cfg.readTimeout()))
                        .setTimeToLive(TimeValue.of(cfg.connectionTtl()))
                        .build())
                .build();
        return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.of(cfg.connectionRequestTimeout()))
                        .setResponseTimeout(Timeout.of(cfg.readTimeout()))
                        .build())
                .evictExpiredConnections()
                .evictIdleConnections(TimeValue.of(cfg.idleEviction()))
                .disableCookieManagement()
                .disableRedirectHandling()
                .build();
    }

    private static void closeQuietly(String name, CloseableHttpClient client) {
        try {
            client.close();
        } catch (IOException ex) {
            log.warn("[BACKEND-CLIENT] Failed to close HTTP client '{}': {}", name, ex.getMessage());
        }
    }

    /**
     * @param name    key under {@code backend.clients} in the YAML, for example {@code account-service}
     * @param apiType the {@code @HttpExchange} interface to implement
     * @throws IllegalStateException if no configuration exists for {@code name}
     */
    public <T> T create(String name, Class<T> apiType) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(apiType, "apiType");
        BackendProperties.ClientConfig cfg = requireConfig(name);
        CloseableHttpClient httpClient = buildHttpClient(cfg);
        try {
            RestClient client = restClientBuilder.clone()
                    .baseUrl(cfg.baseUrl())
                    .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                    .requestInterceptor(serviceAuthInterceptor)
                    .defaultStatusHandler(HttpStatusCode::isError, (_, res) -> {
                        throw new BackendException(name, res.getStatusCode().value());
                    })
                    .build();
            T api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client))
                    .build()
                    .createClient(apiType);
            httpClients.add(httpClient);
            log.info("[BACKEND-CLIENT] Created '{}' for {} -> {} (connectTimeout={}, readTimeout={}, maxConnections={}, maxPerRoute={})",
                    name, apiType.getSimpleName(), cfg.baseUrl(), cfg.connectTimeout(), cfg.readTimeout(),
                    cfg.maxConnections(), cfg.maxPerRoute());
            return api;
        } catch (RuntimeException ex) {
            closeQuietly(name, httpClient);
            throw ex;
        }
    }

    private BackendProperties.ClientConfig requireConfig(String name) {
        Map<String, BackendProperties.ClientConfig> clients = properties.clients();
        BackendProperties.ClientConfig cfg = (clients == null) ? null : clients.get(name);
        if (cfg == null) {
            throw new IllegalStateException("""
                    Missing backend client configuration for '%s'.
                    Define it under 'backend.clients.%s' in the YAML.
                    Configured clients: %s
                    """.formatted(name, name, clients == null ? List.of() : clients.keySet())
            );
        }
        return cfg;
    }

    @PreDestroy
    void shutdown() {
        httpClients.forEach(c -> closeQuietly("pool", c));
        httpClients.clear();
    }
}