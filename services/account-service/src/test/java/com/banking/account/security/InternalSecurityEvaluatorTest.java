package com.banking.account.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenProvider;
import com.banking.security.service.ServiceTokenVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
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
    void rejectsSpoofedHeaderAndEnforcesCustomerIdorEvenWithValidServiceToken() {
        final var provider = new ServiceTokenProvider(
                "bank-mcp", "classpath:key/service_private_key.pem", 60L);
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");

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
                ServiceTokenConstants.BEARER_PREFIX + provider.getServiceToken()
        );
        final var forwardedEvaluator = new InternalSecurityEvaluator(forwardedRequest, verifier);

        // Customer ownership must still be enforced for read operations
        assertFalse(forwardedEvaluator.isInternalReadAllowed());
        // Signed internal service operations (e.g. debit/credit from payment/saga) are cryptographically trusted
        assertTrue(forwardedEvaluator.isInternalRequest());
    }
}
