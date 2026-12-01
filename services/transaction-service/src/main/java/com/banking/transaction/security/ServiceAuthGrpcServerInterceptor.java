package com.banking.transaction.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Global gRPC server interceptor that authenticates every incoming RPC against the classpath
 * service RSA public key before dispatching to {@code TransactionGrpcService}.
 */
@Slf4j
@Component
@GlobalServerInterceptor
@RequiredArgsConstructor
public class ServiceAuthGrpcServerInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of(ServiceTokenConstants.AUTHORIZATION_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> SERVICE_TOKEN_KEY =
            Metadata.Key.of(ServiceTokenConstants.SERVICE_TOKEN_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private final ServiceTokenVerifier serviceTokenVerifier;

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            final ServerCall<ReqT, RespT> call,
            final Metadata headers,
            final ServerCallHandler<ReqT, RespT> next) {
        final String tokenHeader = resolveTokenHeader(headers);
        final Optional<ServiceTokenVerifier.ServicePrincipal> principal = serviceTokenVerifier.verify(tokenHeader);
        if (principal.isEmpty()) {
            log.warn("[GrpcServerAuth:Denied] method={}, reason=missing_or_invalid_service_token",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(Status.UNAUTHENTICATED.withDescription("Valid internal service JWT is required"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        log.trace("[GrpcServerAuth:Allowed] method={}, service={}",
                call.getMethodDescriptor().getFullMethodName(), principal.get().serviceName());
        return next.startCall(call, headers);
    }

    private static String resolveTokenHeader(final Metadata headers) {
        final String serviceHeader = headers.get(SERVICE_TOKEN_KEY);
        if (serviceHeader != null && !serviceHeader.isBlank()) {
            return serviceHeader;
        }
        return headers.get(AUTHORIZATION_KEY);
    }
}
