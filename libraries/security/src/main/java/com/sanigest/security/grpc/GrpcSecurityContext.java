package com.sanigest.security.grpc;

import com.sanigest.security.service.ServiceIdentity;

import io.grpc.Context;
import io.grpc.Status;

import java.util.Optional;

import org.springframework.security.oauth2.jwt.Jwt;

public final class GrpcSecurityContext {

    static final Context.Key<Jwt> JWT =
        Context.key("authenticated-jwt");

    static final Context.Key<ServiceIdentity> SERVICE =
        Context.key("authenticated-service");

    private GrpcSecurityContext() {}

    /** Contexto con el servicio llamador ya autenticado (lo usa {@code ServiceAuthenticationInterceptor}). */
    public static Context withService(Context context, ServiceIdentity identity) {
        return context.withValue(SERVICE, identity);
    }

    /**
     * Servicio que hizo la llamada actual, si la autenticó {@code ServiceAuthenticationInterceptor}. Sirve para
     * auditar y decidir; nunca sustituye la identidad del usuario en operaciones delegadas.
     */
    public static Optional<ServiceIdentity> getServiceIdentity() {
        return Optional.ofNullable(SERVICE.get());
    }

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