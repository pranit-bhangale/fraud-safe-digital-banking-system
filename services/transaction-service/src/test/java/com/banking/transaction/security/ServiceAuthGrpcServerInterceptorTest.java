package com.banking.transaction.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenProvider;
import com.banking.security.service.ServiceTokenVerifier;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServiceAuthGrpcServerInterceptorTest {

    private static final Metadata.Key<String> SERVICE_TOKEN_KEY =
            Metadata.Key.of(ServiceTokenConstants.SERVICE_TOKEN_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    @Mock
    private ServerCall<String, String> serverCall;

    @Mock
    private ServerCallHandler<String, String> nextHandler;

    @Test
    void rejectsMissingServiceTokenWithUnauthenticated() {
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");
        final var interceptor = new ServiceAuthGrpcServerInterceptor(verifier);
        when(serverCall.getMethodDescriptor()).thenReturn(testMethodDescriptor());

        interceptor.interceptCall(serverCall, new Metadata(), nextHandler);

        final ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(serverCall).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(nextHandler, never()).startCall(any(), any());
    }

    @Test
    void allowsValidSignedServiceTokenFromClasspathKeys() {
        final var provider = new ServiceTokenProvider(
                "account-service", "classpath:key/service_private_key.pem", 60L);
        final var verifier = new ServiceTokenVerifier("classpath:key/service_public_key.pem");
        final var interceptor = new ServiceAuthGrpcServerInterceptor(verifier);
        when(serverCall.getMethodDescriptor()).thenReturn(testMethodDescriptor());

        final Metadata headers = new Metadata();
        headers.put(SERVICE_TOKEN_KEY, ServiceTokenConstants.BEARER_PREFIX + provider.getServiceToken());

        interceptor.interceptCall(serverCall, headers, nextHandler);

        verify(nextHandler).startCall(serverCall, headers);
        verify(serverCall, never()).close(any(), any());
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
