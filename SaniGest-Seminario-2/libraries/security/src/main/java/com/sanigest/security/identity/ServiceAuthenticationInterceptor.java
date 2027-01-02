package com.sanigest.security.identity;

import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Authentication and authorization of the incoming service. Fails closed: without a valid service credential, with
 * an insufficient scope or with a caller the matrix does not authorize for the method, the call is closed before
 * reaching the service. It trusts only the signed token; no other metadata (identity headers, userId, service
 * names) is considered.
 * <p>
 * It must go <b>before</b> (more external than) {@code GrpcAuthenticationInterceptor}: all current operations are
 * <i>delegated</i> and require both identities, the calling service's and the user's.
 */
public final class ServiceAuthenticationInterceptor implements ServerInterceptor {

    /** Header of the service credential. Different from {@code authorization}, which carries the user. */
    public static final Metadata.Key<String> SERVICE_AUTHORIZATION =
        Metadata.Key.of("x-service-authorization", Metadata.ASCII_STRING_MARSHALLER);

    private static final Logger log = LoggerFactory.getLogger(ServiceAuthenticationInterceptor.class);

    private final JwtDecoder decoder;
    private final ServiceAuthenticationProperties properties;

    public ServiceAuthenticationInterceptor(JwtDecoder serviceDecoder, ServiceAuthenticationProperties properties) {
        this.decoder = Objects.requireNonNull(serviceDecoder, "serviceDecoder");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
            ServerCallHandler<Q, R> next) {
        String method = call.getMethodDescriptor().getFullMethodName();
        String header = headers.get(SERVICE_AUTHORIZATION);
        if (header == null || !header.startsWith("Bearer ") || header.substring(7).isBlank()) {
            return reject(call, Status.UNAUTHENTICATED, "missing", method);
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(header.substring(7));
        } catch (JwtException | IllegalArgumentException exception) {
            return reject(call, Status.UNAUTHENTICATED, "invalid", method);
        }
        Set<String> scopes = readScopes(jwt);
        if (!scopes.contains(properties.requiredScope())) {
            return reject(call, Status.PERMISSION_DENIED, "scope", method);
        }
        String clientId = jwt.getClaimAsString("azp");
        if (!properties.allows(clientId, method)) {
            return reject(call, Status.PERMISSION_DENIED, "caller", method);
        }
        Context context = GrpcSecurityContext.withService(Context.current(), new ServiceIdentity(clientId, scopes));
        return Contexts.interceptCall(context, call, headers, next);
    }

    private static Set<String> readScopes(Jwt jwt) {
        String scope = jwt.getClaimAsString("scope");
        return scope == null ? Set.of()
            : Arrays.stream(scope.split(" ")).filter(text -> !text.isBlank()).collect(Collectors.toUnmodifiableSet());
    }

    private static <Q, R> ServerCall.Listener<Q> reject(ServerCall<Q, R> call, Status status, String reason,
            String method) {
        // Only the reason and the method: never the token or its claims.
        log.warn("Service call rejected: reason={}, method={}", reason, method);
        call.close(status.withDescription(status.getCode() == Status.Code.UNAUTHENTICATED
            ? "Service authentication required" : "Service not authorized for this operation"), new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
