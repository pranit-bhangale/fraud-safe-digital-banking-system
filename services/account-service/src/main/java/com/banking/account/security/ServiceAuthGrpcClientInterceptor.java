package com.banking.account.security;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenProvider;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.stereotype.Component;

/**
 * Global gRPC client interceptor that attaches a classpath-signed RS256 service JWT
 * to outgoing RPC metadata headers. Works across servlet and async worker threads.
 */
@Slf4j
@Component
@GlobalClientInterceptor
@RequiredArgsConstructor
public class ServiceAuthGrpcClientInterceptor implements ClientInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION_KEY =
            Metadata.Key.of(ServiceTokenConstants.AUTHORIZATION_HEADER, Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> SERVICE_TOKEN_KEY =
            Metadata.Key.of(ServiceTokenConstants.SERVICE_TOKEN_HEADER, Metadata.ASCII_STRING_MARSHALLER);

    private final ServiceTokenProvider serviceTokenProvider;

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
            final MethodDescriptor<ReqT, RespT> method,
            final CallOptions callOptions,
            final Channel next) {
        return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
            @Override
            public void start(final Listener<RespT> responseListener, final Metadata headers) {
                final String bearer = ServiceTokenConstants.BEARER_PREFIX + serviceTokenProvider.getServiceToken();
                headers.put(AUTHORIZATION_KEY, bearer);
                headers.put(SERVICE_TOKEN_KEY, bearer);
                log.trace("[GrpcClientAuth] Attached service JWT for method={}", method.getFullMethodName());
                super.start(responseListener, headers);
            }
        };
    }
}
