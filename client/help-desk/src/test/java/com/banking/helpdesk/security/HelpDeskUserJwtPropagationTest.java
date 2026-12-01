package com.banking.helpdesk.security;

import com.banking.helpdesk.cache.service.AgentCacheService;
import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenProvider;
import com.banking.security.service.ServiceTokenVerifier;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpDeskUserJwtPropagationTest {

    @Test
    void propagatesUserJwtThroughToolCallbackAndMcpCustomizerThenCleansThreadLocal() {
        final var provider = new ServiceTokenProvider(
                "help-desk", "classpath:key/service_private_key.pem", 60L);
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");
        final McpSyncHttpClientRequestCustomizer customizer = (builder, method, endpoint, body, context) -> {
            final String userAuth = McpAuthContext.resolveCurrentAuthorization();
            if (userAuth != null && !userAuth.isBlank()) {
                builder.setHeader(ServiceTokenConstants.AUTHORIZATION_HEADER, userAuth);
            }
            builder.setHeader(ServiceTokenConstants.SERVICE_TOKEN_HEADER,
                    ServiceTokenConstants.BEARER_PREFIX + provider.getServiceToken());
        };

        final AtomicReference<HttpRequest> capturedRequest = new AtomicReference<>();
        final ToolCallback delegate = new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name("get_account_detail")
                        .description("test")
                        .inputSchema("{}")
                        .build();
            }

            @Override
            public String call(final String toolInput) {
                return "ok";
            }

            @Override
            public String call(final String toolInput, final ToolContext toolContext) {
                final HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create("http://localhost:9999/mcp"));
                customizer.customize(reqBuilder, "POST", URI.create("http://localhost:9999/mcp"), "{}", null);
                capturedRequest.set(reqBuilder.build());
                return "ok";
            }
        };

        final var propagating = new AuthPropagatingToolCallback(delegate);
        final String result = propagating.call(
                "{\"accountNo\":\"ACC-1\"}",
                new ToolContext(Map.of(McpAuthContext.TOOL_CONTEXT_AUTH_KEY, "Bearer customer-jwt-123"))
        );

        assertEquals("ok", result);
        assertNull(McpAuthContext.resolveCurrentAuthorization(), "ThreadLocal must be cleared after call");

        final HttpRequest request = capturedRequest.get();
        assertEquals("Bearer customer-jwt-123",
                request.headers().firstValue(ServiceTokenConstants.AUTHORIZATION_HEADER).orElse(null));
        assertTrue(verifier.isValidServiceHeader(
                request.headers().firstValue(ServiceTokenConstants.SERVICE_TOKEN_HEADER).orElse(null)));
    }

    @Test
    void scopesCachePerUserAndBypassesAccountQueries() {
        final var cacheService = new AgentCacheService();

        assertNotEquals(
                AgentCacheService.scopedKey("user-1", "What can you do?"),
                AgentCacheService.scopedKey("user-2", "What can you do?")
        );
        assertTrue(cacheService.isCacheBypassed("What is my account balance for ACC-123?"));
        assertTrue(cacheService.isCacheBypassed("Check transaction TXN-555"));
        assertFalse(cacheService.isCacheBypassed("What services do you provide?"));
    }
}
