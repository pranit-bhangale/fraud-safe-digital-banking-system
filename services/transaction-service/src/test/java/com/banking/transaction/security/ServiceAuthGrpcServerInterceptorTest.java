package com.banking.transaction.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceAuthGrpcServerInterceptorTest {

    private static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of(ServiceTokenConstants.AUTHORIZATION_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> INTERNAL_SECRET_KEY =
            Metadata.Key.of(ServiceTokenConstants.INTERNAL_SECRET_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    @Mock
    private ServerCall<String, String> serverCall;

    @Mock
    private ServerCallHandler<String, String> nextHandler;

    @Test
    void rejectsMissingJwtWithUnauthenticated() throws Exception {
        final KeyPair kp = generateRsaKeyPair();
        final var verifier = new ServiceTokenVerifier((RSAPublicKey) kp.getPublic());
        final var interceptor = new ServiceAuthGrpcServerInterceptor(verifier, "secret-123");
        when(serverCall.getMethodDescriptor()).thenReturn(testMethodDescriptor());

        interceptor.interceptCall(serverCall, new Metadata(), nextHandler);

        final ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(serverCall).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(nextHandler, never()).startCall(any(), any());
    }

    @Test
    void allowsSingleForwardedUserJwtWithPublicKey() throws Exception {
        final KeyPair kp = generateRsaKeyPair();
        final String userJwt = signAccessJwt(UUID.randomUUID().toString(), kp.getPrivate(), 60L);
        final var verifier = new ServiceTokenVerifier((RSAPublicKey) kp.getPublic());
        final var interceptor = new ServiceAuthGrpcServerInterceptor(verifier, "");
        when(serverCall.getMethodDescriptor()).thenReturn(testMethodDescriptor());

        final Metadata headers = new Metadata();
        headers.put(AUTHORIZATION_KEY, ServiceTokenConstants.BEARER_PREFIX + userJwt);

        interceptor.interceptCall(serverCall, headers, nextHandler);

        verify(nextHandler).startCall(serverCall, headers);
        verify(serverCall, never()).close(any(), any());
    }

    @Test
    void allowsValidInternalSecretWithoutSecondJwt() throws Exception {
        final KeyPair kp = generateRsaKeyPair();
        final var verifier = new ServiceTokenVerifier((RSAPublicKey) kp.getPublic());
        final var interceptor = new ServiceAuthGrpcServerInterceptor(verifier, "secret-123");
        when(serverCall.getMethodDescriptor()).thenReturn(testMethodDescriptor());

        final Metadata headers = new Metadata();
        headers.put(INTERNAL_SECRET_KEY, "secret-123");

        interceptor.interceptCall(serverCall, headers, nextHandler);

        verify(nextHandler).startCall(serverCall, headers);
        verify(serverCall, never()).close(any(), any());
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

    private static MethodDescriptor<String, String> testMethodDescriptor() {
        final MethodDescriptor.Marshaller<String> noop = new MethodDescriptor.Marshaller<>() {
            @Override
            public InputStream stream(final String value) {
                return new ByteArrayInputStream(new byte[0]);
            }

            @Override
            public String parse(final InputStream stream) {
                return "";
            }
        };
        return MethodDescriptor.<String, String>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName("TransactionService/CreateInitialTransaction")
                .setRequestMarshaller(noop)
                .setResponseMarshaller(noop)
                .build();
    }
}
