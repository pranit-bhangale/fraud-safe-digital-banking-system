package com.banking.transaction.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Global gRPC server interceptor that authenticates every incoming RPC using either
 * the caller's single RS256 {@code Authorization: Bearer <jwt>} verified against
 * {@code public_key.pem} or a valid {@code X-Internal-Secret} header.
 */
@Slf4j
@Component
@GlobalServerInterceptor
public class ServiceAuthGrpcServerInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of(ServiceTokenConstants.AUTHORIZATION_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> SERVICE_TOKEN_KEY =
            Metadata.Key.of(ServiceTokenConstants.SERVICE_TOKEN_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> INTERNAL_SECRET_KEY =
            Metadata.Key.of(ServiceTokenConstants.INTERNAL_SECRET_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private final ServiceTokenVerifier serviceTokenVerifier;
    private final String internalSecret;

    public ServiceAuthGrpcServerInterceptor(final ServiceTokenVerifier serviceTokenVerifier) {
        this(serviceTokenVerifier, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ServiceAuthGrpcServerInterceptor(
            final ServiceTokenVerifier serviceTokenVerifier,
            @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}") final String internalSecret) {
        this.serviceTokenVerifier = serviceTokenVerifier;
        this.internalSecret = internalSecret != null ? internalSecret.strip() : "";
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            final ServerCall<ReqT, RespT> call,
            final Metadata headers,
            final ServerCallHandler<ReqT, RespT> next) {
        final String providedSecret = headers.get(INTERNAL_SECRET_KEY);
        if (ServiceTokenVerifier.isValidInternalSecret(providedSecret, this.internalSecret)) {
            log.trace("[GrpcServerAuth:AllowedBySecret] method={}", call.getMethodDescriptor().getFullMethodName());
            return next.startCall(call, headers);
        }

        final String tokenHeader = resolveTokenHeader(headers);
        final Optional<ServiceTokenVerifier.ServicePrincipal> principal = serviceTokenVerifier.verifyJwt(tokenHeader);
        if (principal.isEmpty()) {
            log.warn("[GrpcServerAuth:Denied] method={}, reason=missing_or_invalid_jwt",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(Status.UNAUTHENTICATED.withDescription("Valid Bearer JWT is required"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }

        log.trace("[GrpcServerAuth:Allowed] method={}, subject={}",
                call.getMethodDescriptor().getFullMethodName(), principal.get().serviceName());
        return next.startCall(call, headers);
    }

    private static String resolveTokenHeader(final Metadata headers) {
        final String authHeader = headers.get(AUTHORIZATION_KEY);
        if (authHeader != null && !authHeader.isBlank()) {
            return authHeader;
        }
        return headers.get(SERVICE_TOKEN_KEY);
    }
}
