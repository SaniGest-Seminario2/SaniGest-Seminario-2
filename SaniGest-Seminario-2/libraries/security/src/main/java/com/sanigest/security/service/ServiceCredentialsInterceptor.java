package com.sanigest.security.service;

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
 * Añade la credencial de servicio ({@code x-service-authorization}) a cada llamada gRPC saliente. Si no se puede
 * obtener un token, la llamada termina con {@code UNAVAILABLE} sin enviarse: nunca sale una llamada sin identidad de
 * servicio. El JWT del usuario (cabecera {@code authorization}) lo pone el cliente de cada servicio y no se toca.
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
                    token = tokens.token();
                } catch (ServiceTokenException e) {
                    throw Status.UNAVAILABLE.withDescription("No se pudo obtener la credencial de servicio")
                        .asRuntimeException();
                }
                headers.discardAll(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION);
                headers.put(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION, "Bearer " + token);
                delegate().start(listener, headers);
            }
        };
    }
}
