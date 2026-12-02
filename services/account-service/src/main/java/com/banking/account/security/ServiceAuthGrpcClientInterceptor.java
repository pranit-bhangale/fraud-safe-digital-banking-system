package com.banking.account.security;

import com.banking.security.service.ServiceAuthRestClientInterceptor;
import com.banking.security.service.ServiceTokenConstants;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.stereotype.Component;

/**
 * Global gRPC client interceptor that forwards the caller's single RS256 user JWT
 * ({@code Authorization: Bearer <jwt>}) across virtual-thread worker invocations
 * and attaches {@code X-Internal-Secret} when configured.
 */
@Slf4j
@Component
@GlobalClientInterceptor
public class ServiceAuthGrpcClientInterceptor implements ClientInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of(ServiceTokenConstants.AUTHORIZATION_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> INTERNAL_SECRET_KEY =
            Metadata.Key.of(ServiceTokenConstants.INTERNAL_SECRET_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private static final ThreadLocal<String> BOUND_AUTHORIZATION = new ThreadLocal<>();

    private final String internalSecret;

    public ServiceAuthGrpcClientInterceptor(
            @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}") final String internalSecret) {
        this.internalSecret = internalSecret != null ? internalSecret.strip() : "";
    }

    public static <T> T runWithCapturedAuthorization(final String authorization, final java.util.function.Supplier<T> action) {
        if (authorization == null || authorization.isBlank()) {
            return action.get();
        }
        final String previous = BOUND_AUTHORIZATION.get();
        BOUND_AUTHORIZATION.set(authorization);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                BOUND_AUTHORIZATION.remove();
            } else {
                BOUND_AUTHORIZATION.set(previous);
            }
        }
    }

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
            final MethodDescriptor<ReqT, RespT> method,
            final CallOptions callOptions,
            final Channel next) {
        return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
            @Override
            public void start(final Listener<RespT> responseListener, final Metadata headers) {
                String auth = BOUND_AUTHORIZATION.get();
                if (auth == null || auth.isBlank()) {
                    auth = ServiceAuthRestClientInterceptor.resolveInboundAuthorization();
                }
                if (auth != null && !auth.isBlank()) {
                    headers.put(AUTHORIZATION_KEY, auth);
                }
                if (!internalSecret.isBlank()) {
                    headers.put(INTERNAL_SECRET_KEY, internalSecret);
                }
                log.trace("[GrpcClientAuth] Propagated single auth headers for method={}", method.getFullMethodName());
                super.start(responseListener, headers);
            }
        };
    }
}
