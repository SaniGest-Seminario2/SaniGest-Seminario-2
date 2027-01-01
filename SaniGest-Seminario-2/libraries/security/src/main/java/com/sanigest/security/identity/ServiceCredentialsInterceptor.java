package com.sanigest.security.identity;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ClientInterceptors;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;

import java.util.Objects;

/**
 * Adds the service credential ({@code x-service-authorization}) to every outgoing gRPC call. If a token cannot be
 * obtained, the call ends with {@code UNAVAILABLE} without being sent: a call never goes out without a service
 * identity. The user's JWT ({@code authorization} header) is set by each service's client and is not touched.
 */
public final class ServiceCredentialsInterceptor implements ClientInterceptor {

    private final ServiceTokenProvider tokens;

    public ServiceCredentialsInterceptor(ServiceTokenProvider tokens) {
        this.tokens = Objects.requireNonNull(tokens, "tokens");
    }

    @Override
    public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions options, Channel next) {
        return new ClientInterceptors.CheckedForwardingClientCall<>(next.newCall(method, options)) {
            @Override
            protected void checkedStart(Listener<R> listener, Metadata headers) throws Exception {
                String token;
                try {
                    token = tokens.getToken();
                } catch (ServiceTokenException exception) {
                    throw Status.UNAVAILABLE.withDescription("The service credential could not be obtained")
                        .asRuntimeException();
                }
                headers.discardAll(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION);
                headers.put(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION, "Bearer " + token);
                delegate().start(listener, headers);
            }
        };
    }
}
