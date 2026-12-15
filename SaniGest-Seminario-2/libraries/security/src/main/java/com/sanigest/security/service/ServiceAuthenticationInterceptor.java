package com.sanigest.security.service;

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
 * Autenticación y autorización de servicio entrante. Falla cerrado: sin credencial de servicio válida, con un scope
 * insuficiente o con un llamador que la matriz no autoriza para el método, la llamada se cierra antes de llegar al
 * servicio. Solo confía en el token firmado; ningún otro metadato (cabeceras de identidad, userId, nombres de
 * servicio) se considera.
 * <p>
 * Debe ir <b>antes</b> (más externo) que {@code GrpcAuthenticationInterceptor}: todas las operaciones actuales son
 * <i>delegadas</i> y exigen ambas identidades, la del servicio llamador y la del usuario.
 */
public final class ServiceAuthenticationInterceptor implements ServerInterceptor {

    /** Cabecera de la credencial de servicio. Distinta de {@code authorization}, que transporta al usuario. */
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
        } catch (JwtException | IllegalArgumentException e) {
            return reject(call, Status.UNAUTHENTICATED, "invalid", method);
        }
        Set<String> scopes = scopes(jwt);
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

    private static Set<String> scopes(Jwt jwt) {
        String scope = jwt.getClaimAsString("scope");
        return scope == null ? Set.of()
            : Arrays.stream(scope.split(" ")).filter(s -> !s.isBlank()).collect(Collectors.toUnmodifiableSet());
    }

    private static <Q, R> ServerCall.Listener<Q> reject(ServerCall<Q, R> call, Status status, String reason,
            String method) {
        // Solo el motivo y el método: nunca el token ni sus claims.
        log.warn("Llamada de servicio rechazada: reason={}, method={}", reason, method);
        call.close(status.withDescription(status.getCode() == Status.Code.UNAUTHENTICATED
            ? "Se requiere autenticación de servicio" : "Servicio no autorizado para esta operación"), new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
