package com.sanigest.security.grpc;

import io.grpc.Context;
import io.grpc.Status;
import org.springframework.security.oauth2.jwt.Jwt;

public final class GrpcSecurityContext {

    static final Context.Key<Jwt> JWT =
        Context.key("authenticated-jwt");

    private GrpcSecurityContext() {}

    public static Jwt getJwt() {
        Jwt jwt = JWT.get();

        if (jwt == null) {
            throw Status.UNAUTHENTICATED
                .withDescription("Se requiere autenticación")
                .asRuntimeException();
        }

        return jwt;
    }

    public static String getSubject() {
        return getJwt().getSubject();
    }

    public static String getIssuer() {
        return getJwt().getIssuer().toString();
    }

    public static String getEmail() {
        return getJwt().getClaimAsString("email");
    }

    public static String getFirstName() {
        return getJwt().getClaimAsString("given_name");
    }

    public static String getLastName() {
        return getJwt().getClaimAsString("family_name");
    }

    public static boolean isEmailVerified() {
        return Boolean.TRUE.equals(
            getJwt().getClaimAsBoolean("email_verified")
        );
    }
}