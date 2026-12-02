package com.banking.helpdesk.security;

import com.banking.helpdesk.cache.service.AgentCacheService;
import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpDeskUserJwtPropagationTest {

    @Test
    void propagatesSingleUserJwtThroughToolCallbackAndMcpCustomizerThenCleansThreadLocal() throws Exception {
        final KeyPair kp = generateRsaKeyPair();
        final String singleUserJwt = signAccessJwt(UUID.randomUUID().toString(), kp.getPrivate(), 60L);
        final var verifier = new ServiceTokenVerifier((RSAPublicKey) kp.getPublic());

        final McpSyncHttpClientRequestCustomizer customizer = (builder, method, endpoint, body, context) -> {
            final String userAuth = McpAuthContext.resolveCurrentAuthorization();
            if (userAuth != null && !userAuth.isBlank()) {
                builder.setHeader(ServiceTokenConstants.AUTHORIZATION_HEADER, userAuth);
            }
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
        final String bearer = ServiceTokenConstants.BEARER_PREFIX + singleUserJwt;
        final String result = propagating.call(
                "{\"accountNo\":\"ACC-1\"}",
                new ToolContext(Map.of(McpAuthContext.TOOL_CONTEXT_AUTH_KEY, bearer))
        );

        assertEquals("ok", result);
        assertNull(McpAuthContext.resolveCurrentAuthorization(), "ThreadLocal must be cleared after call");

        final HttpRequest request = capturedRequest.get();
        final String forwardedAuth = request.headers().firstValue(ServiceTokenConstants.AUTHORIZATION_HEADER).orElse(null);
        assertEquals(bearer, forwardedAuth);
        assertTrue(verifier.isValidJwtHeader(forwardedAuth));
        assertTrue(request.headers().firstValue(ServiceTokenConstants.SERVICE_TOKEN_HEADER).isEmpty(),
                "Must not emit a second service JWT");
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

    private static KeyPair generateRsaKeyPair() throws Exception {
        final KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private static String signAccessJwt(final String userId, final PrivateKey privateKey, final long ttlSeconds)
            throws Exception {
        final long now = Instant.now().getEpochSecond();
        final String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        final String payloadJson = "{\"jti\":\"%s\",\"sub\":\"%s\",\"type\":\"access\",\"roles\":[\"ROLE_CUSTOMER\"],\"iat\":%d,\"exp\":%d}"
                .formatted(UUID.randomUUID(), userId, now, now + ttlSeconds);
        final String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                payloadJson.getBytes(StandardCharsets.UTF_8));
        final String signingInput = header + "." + payload;
        final Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(privateKey);
        signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        final String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
        return signingInput + "." + sig;
    }
}
