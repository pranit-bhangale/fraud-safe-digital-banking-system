package com.banking.account.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InternalSecurityEvaluatorTest {

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsSpoofedHeaderAndEnforcesCustomerIdorEvenWithValidServiceToken() throws Exception {
        final KeyPair kp = generateRsaKeyPair();
        final String signedServiceToken = signServiceJwt("bank-mcp", kp.getPrivate(), 60L);
        final var verifier = new ServiceTokenVerifier((RSAPublicKey) kp.getPublic());

        final MockHttpServletRequest spoofedRequest = new MockHttpServletRequest();
        spoofedRequest.addHeader("X-Internal-Service", "transaction-service");
        final var spoofEvaluator = new InternalSecurityEvaluator(spoofedRequest, verifier);
        assertFalse(spoofEvaluator.isInternalRequest());
        assertFalse(spoofEvaluator.isInternalReadAllowed());

        // Simulate bank-mcp forwarding a real customer JWT + signed X-Service-Token
        final Jwt customerJwt = Jwt.withTokenValue("customer-token")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(customerJwt, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
        );

        final MockHttpServletRequest forwardedRequest = new MockHttpServletRequest();
        forwardedRequest.addHeader(
                ServiceTokenConstants.SERVICE_TOKEN_HEADER,
                ServiceTokenConstants.BEARER_PREFIX + signedServiceToken
        );
        final var forwardedEvaluator = new InternalSecurityEvaluator(forwardedRequest, verifier);

        // Customer ownership must still be enforced for read operations
        assertFalse(forwardedEvaluator.isInternalReadAllowed());
        // Signed internal service operations (e.g. debit/credit from payment/saga) are cryptographically trusted
        assertTrue(forwardedEvaluator.isInternalRequest());
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        final KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private static String signServiceJwt(final String serviceName, final PrivateKey privateKey, final long ttlSeconds)
            throws Exception {
        final long now = Instant.now().getEpochSecond();
        final String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        final String payloadJson = "{\"jti\":\"%s\",\"sub\":\"%s\",\"type\":\"service\",\"service\":\"%s\",\"roles\":[\"ROLE_INTERNAL_SERVICE\"],\"iat\":%d,\"exp\":%d}"
                .formatted(UUID.randomUUID(), serviceName, serviceName, now, now + ttlSeconds);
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
