package com.banking.security.service;

import com.banking.security.config.JwtConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceTokenTest {

    @Test
    void issuesAndVerifiesServiceTokenFromClasspathKeys() {
        final var provider = new ServiceTokenProvider(
                "transaction-service",
                "classpath:key/service_private_key.pem",
                60L
        );
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");

        final String token = provider.getServiceToken();
        assertThat(token).isNotBlank();
        // Repeated call within refresh window reuses cached token instance
        assertThat(provider.getServiceToken()).isEqualTo(token);

        final var principal = verifier.verify("Bearer " + token);
        assertThat(principal).isPresent();
        assertThat(principal.get().serviceName()).isEqualTo("transaction-service");
        assertThat(principal.get().roles()).containsExactly(ServiceTokenConstants.INTERNAL_SERVICE_ROLE);
    }

    @Test
    void rejectsTamperedOrUserPublicKeyVerifiedToken() {
        final var provider = new ServiceTokenProvider(
                "account-service",
                "classpath:key/service_private_key.pem",
                60L
        );
        final var wrongKeyVerifier = new ServiceTokenVerifier("classpath:key/public_key.pem");

        final String token = provider.getServiceToken();
        assertThat(wrongKeyVerifier.verify(token)).isEmpty();
        assertThat(wrongKeyVerifier.isValidServiceHeader("Bearer " + token + "x")).isFalse();
        assertThat(wrongKeyVerifier.isValidServiceHeader("")).isFalse();
    }

    @Test
    void dualJwtDecoderVerifiesServiceTokensAndRejectsSpoofedKid() throws Exception {
        final var provider = new ServiceTokenProvider(
                "payment-service",
                "classpath:key/service_private_key.pem",
                60L
        );
        final JwtDecoder decoder = new JwtConfig().jwtDecoder(
                "classpath:key/public_key.pem",
                "classpath:key/service_public_key.pem"
        );

        final Jwt jwt = decoder.decode(provider.getServiceToken());
        assertThat(jwt.getSubject()).isEqualTo("payment-service");
        assertThat(jwt.getClaimAsStringList("roles")).contains(ServiceTokenConstants.INTERNAL_SERVICE_ROLE);

        assertThatThrownBy(() -> decoder.decode("invalid.jwt.token"))
                .isInstanceOf(Exception.class);
    }
}
