package com.banking.mcp.factory;

import com.banking.mcp.exception.BackendException;
import com.banking.mcp.properties.BackendProperties;
import com.banking.security.service.ServiceAuthRestClientInterceptor;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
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
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
@RequiredArgsConstructor
public class BackendClientFactory {

    private final RestClient.Builder restClientBuilder;
    private final BackendProperties properties;
    private final ServiceAuthRestClientInterceptor serviceAuthInterceptor;
    private final List<CloseableHttpClient> httpClients = new CopyOnWriteArrayList<>();

    public <T> T create(String name, Class<T> apiType) {
        BackendProperties.ClientConfig cfg = null;
        if (properties != null && properties.clients() != null) {
            cfg = properties.clients().get(name);
        }
        if (cfg == null) {
            // Sensible fallback configuration when not explicitly defined in YAML
            String defaultUrl = switch (name) {
                case "account-service" -> "http://localhost:8082";
                case "transaction-service" -> "http://localhost:8083";
                case "payment-service" -> "http://localhost:8085";
                default -> "http://localhost:8080";
            };
            cfg = new BackendProperties.ClientConfig(
                    defaultUrl,
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(1),
                    Duration.ofMinutes(5),
                    Duration.ofSeconds(30),
                    50,
                    25
            );
        }

        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setMaxConnTotal(cfg.maxConnections())
                .setMaxConnPerRoute(cfg.maxPerRoute())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(cfg.connectTimeout()))
                        .setSocketTimeout(Timeout.of(cfg.readTimeout()))
                        .setTimeToLive(TimeValue.of(cfg.connectionTtl()))
                        .build())
                .build();
        CloseableHttpClient httpClient = HttpClients.custom()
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
        httpClients.add(httpClient);
        RestClient client = restClientBuilder.clone()
                .baseUrl(cfg.baseUrl())
                .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .requestInterceptor(serviceAuthInterceptor)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    throw new BackendException(name, res.getStatusCode().value());
                })
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client))
                .build()
                .createClient(apiType);
    }

    @PreDestroy
    void shutdown() {
        httpClients.forEach(c -> {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        });
    }
}
