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

    /** Context with the calling service already authenticated ({@code ServiceAuthenticationInterceptor} uses it). */
    public static Context withService(Context context, ServiceIdentity identity) {
        return context.withValue(SERVICE, identity);
    }

    /**
     * Service that made the current call, if {@code ServiceAuthenticationInterceptor} authenticated it. Useful
     * for auditing and deciding; it never replaces the user's identity in delegated operations.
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