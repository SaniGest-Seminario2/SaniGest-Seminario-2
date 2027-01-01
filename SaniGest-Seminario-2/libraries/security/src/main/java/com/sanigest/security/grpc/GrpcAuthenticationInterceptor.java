package com.sanigest.security.grpc;

import io.grpc.*;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.Objects;

public final class GrpcAuthenticationInterceptor
        implements ServerInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of(
            "authorization",
            Metadata.ASCII_STRING_MARSHALLER
        );

    private final JwtDecoder decoder;

    public GrpcAuthenticationInterceptor(JwtDecoder decoder) {
        this.decoder = Objects.requireNonNull(decoder);
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
        ServerCall<ReqT, RespT> call,
        Metadata headers,
        ServerCallHandler<ReqT, RespT> next
    ) {
        String authorization = headers.get(AUTHORIZATION);

        if (authorization == null
            || !authorization.startsWith("Bearer ")
            || authorization.substring(7).isBlank()) {

            return reject(call);
        }

        Jwt jwt;

        try {
            jwt = decoder.decode(authorization.substring(7));

            if (jwt.getSubject() == null
                || jwt.getSubject().isBlank()
                || jwt.getIssuer() == null) {

                return reject(call);
            }

        } catch (JwtException | IllegalArgumentException exception) {
            return reject(call);
        }

        Context context = Context.current()
            .withValue(GrpcSecurityContext.JWT, jwt);

        return Contexts.interceptCall(
            context,
            call,
            headers,
            next
        );
    }

    private static <ReqT, RespT> ServerCall.Listener<ReqT> reject(
        ServerCall<ReqT, RespT> call
    ) {
        call.close(
            Status.UNAUTHENTICATED.withDescription(
                "Authentication required"
            ),
            new Metadata()
        );

        return new ServerCall.Listener<ReqT>() {};
    }
}