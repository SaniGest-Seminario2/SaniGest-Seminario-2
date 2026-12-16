package com.sanigest.customer.client;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.customer.dtos.CurrentUserIdentity;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.StatusRuntimeException;

import com.sanigest.cache.CacheKeys;
import com.sanigest.cache.CacheService;
import com.sanigest.cache.NoOpCacheService;
import com.sanigest.customer.config.CurrentUserCacheProperties;
import com.sanigest.security.grpc.GrpcSecurityContext;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Resuelve el UUID interno del usuario del JWT con {@code GetCurrentUser} de User Service, que exige correo verificado
 * y estado {@code ACTIVE}. Nunca usa el {@code sub} de Keycloak como identificador.
 * <p>
 * Llamada remota bloqueante con deadline: invocarla antes de abrir una transacción.
 * <p>
 * La identidad ya validada se cachea por {@code (issuer, sub)} del JWT del contexto gRPC durante
 * {@code customer.current-user-cache.ttl}; una suspensión tarda como máximo ese TTL en surtir efecto aquí. Solo se usa
 * la caché si ese JWT es el mismo del header recibido. Los errores nunca se cachean.
 */
@Component
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);

    private final UserServiceClient client;
    private final Supplier<Jwt> contextJwt;
    private final CacheService cache;
    private final Duration cacheTtl;

    @Autowired
    public CurrentUserResolver(UserServiceClient client, CacheService cache, CurrentUserCacheProperties cacheProperties) {
        this(client, GrpcSecurityContext::getJwt, cache, cacheProperties.ttl());
    }

    /** Sin caché (pruebas). */
    public CurrentUserResolver(UserServiceClient client) {
        this(client, () -> null, new NoOpCacheService(), Duration.ofMinutes(1));
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> contextJwt, CacheService cache, Duration cacheTtl) {
        this.client = Objects.requireNonNull(client, "client");
        this.contextJwt = Objects.requireNonNull(contextJwt, "contextJwt");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.cacheTtl = Objects.requireNonNull(cacheTtl, "cacheTtl");
    }

    /** @param authorization header {@code Bearer <jwt>} ya validado por el interceptor gRPC */
    public CurrentUserIdentity resolve(String authorization) {
        Optional<String> key = cacheKey(authorization);
        if (key.isPresent()) {
            Optional<CurrentUserIdentity> cached = cache.get(key.get(), CurrentUserIdentity.class);
            if (cached.isPresent()) return cached.get();
        }
        CurrentUserIdentity identity = fetch(authorization);
        key.ifPresent(k -> cache.put(k, identity, cacheTtl));
        return identity;
    }

    /**
     * Hash de (issuer, sub) del JWT validado del contexto, solo si es el del header: el header lo arma el llamador y
     * no se confía en él para elegir la entrada. Sin contexto o sin claims no se cachea.
     */
    private Optional<String> cacheKey(String authorization) {
        Jwt jwt;
        try {
            jwt = contextJwt.get();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (jwt == null || authorization == null || jwt.getIssuer() == null || jwt.getSubject() == null
            || jwt.getSubject().isBlank() || !authorization.equals("Bearer " + jwt.getTokenValue())) {
            return Optional.empty();
        }
        return Optional.of("current-user:" + CacheKeys.hash(jwt.getIssuer().toString(), jwt.getSubject()));
    }

    private CurrentUserIdentity fetch(String authorization) {
        UserResponse user;
        try {
            user = client.getCurrentUser(authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "usuarios");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "La cuenta no se encuentra activa");
        }
        if (!user.getEmailVerified()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "Debe verificar su correo electrónico");
        }
        return new CurrentUserIdentity(parseUserId(user.getId()));
    }

    private static UUID parseUserId(String id) {
        try {
            UUID userId = UUID.fromString(id);
            // UUID.fromString acepta formas abreviadas; se exige la canónica.
            if (userId.toString().equalsIgnoreCase(id)) return userId;
        } catch (IllegalArgumentException ignored) {
            // se trata abajo
        }
        log.warn("User Service devolvió un identificador de usuario inválido");
        throw new ServiceException(ErrorCode.INTERNAL, "Error interno del servidor");
    }
}
