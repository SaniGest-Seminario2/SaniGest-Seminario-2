package com.sanigest.company.client;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import com.sanigest.cache.CacheKeys;
import com.sanigest.cache.CacheService;
import com.sanigest.cache.NoOpCacheService;
import com.sanigest.company.config.CurrentUserCacheProperties;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.security.oauth2.jwt.Jwt;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.utils.EmailNormalizer;

/**
 * Resuelve la identidad interna (UUID de User Service) del usuario autenticado en la llamada gRPC actual.
 * <p>
 * Propaga el JWT original, ya validado por Company Service, a {@code GetCurrentUser}; User Service lo valida
 * de nuevo. Nunca usa el {@code sub} de Keycloak como identificador interno ni aprovisiona usuarios.
 * <p>
 * Es una llamada remota bloqueante acotada por deadline: invocarla antes de abrir una transacción de base de datos.
 * <p>
 * {@link #resolve()} cachea la identidad ya validada (activa y con correo verificado) por {@code (issuer, sub)}
 * durante {@code company.current-user-cache.ttl}: el mapeo a UUID no cambia, y una suspensión tarda como máximo ese
 * TTL en surtir efecto aquí. Los errores nunca se cachean. {@link #resolveWithTokenEmail()} no usa la caché: compara
 * correos para autorizar y debe ver el perfil actual.
 */
@Component
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);

    static final String EMAIL_MISMATCH =
        "El correo de su sesión no coincide con su perfil. Cierre sesión e inicie sesión nuevamente";

    private final UserServiceClient client;
    private final Supplier<Jwt> authenticatedJwt;
    private final CacheService cache;
    private final Duration cacheTtl;

    @Autowired
    public CurrentUserResolver(UserServiceClient client, CacheService cache, CurrentUserCacheProperties cacheProperties) {
        this(client, GrpcSecurityContext::getJwt, cache, cacheProperties.ttl());
    }

    /** Sin caché (pruebas). */
    public CurrentUserResolver(UserServiceClient client) {
        this(client, GrpcSecurityContext::getJwt);
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> authenticatedJwt) {
        this(client, authenticatedJwt, new NoOpCacheService(), Duration.ofMinutes(1));
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> authenticatedJwt, CacheService cache, Duration cacheTtl) {
        this.client = Objects.requireNonNull(client, "client");
        this.authenticatedJwt = Objects.requireNonNull(authenticatedJwt, "authenticatedJwt");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.cacheTtl = Objects.requireNonNull(cacheTtl, "cacheTtl");
    }

    public CurrentUserIdentity resolve() {
        Jwt jwt = authenticatedJwt();
        Optional<String> key = cacheKey(jwt);
        if (key.isPresent()) {
            Optional<CurrentUserIdentity> cached = cache.get(key.get(), CurrentUserIdentity.class);
            if (cached.isPresent()) return cached.get();
        }
        CurrentUserIdentity identity = resolve(jwt);
        key.ifPresent(k -> cache.put(k, identity, cacheTtl));
        return identity;
    }

    /** Hash de (issuer, sub): la clave no expone el sujeto de Keycloak. Sin ambos claims no se cachea. */
    private static Optional<String> cacheKey(Jwt jwt) {
        if (jwt.getIssuer() == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) return Optional.empty();
        return Optional.of("current-user:" + CacheKeys.hash(jwt.getIssuer().toString(), jwt.getSubject()));
    }

    /**
     * Como {@link #resolve()}, pero además exige que el correo del JWT validado (claims {@code email} y
     * {@code email_verified}) coincida, normalizado, con el correo de la proyección de User Service. Es para
     * operaciones cuya autorización depende del correo (aceptar una invitación): si la proyección quedó
     * desactualizada respecto de la identidad autenticada, se rechaza en lugar de confiar en ella.
     * <p>
     * No actualiza User Service. Un JWT sin claim {@code email} se rechaza.
     *
     * @throws ServiceException PERMISSION_DENIED si los correos no coinciden o el JWT no declara un correo verificado
     */
    public CurrentUserIdentity resolveWithTokenEmail() {
        Jwt jwt = authenticatedJwt();
        CurrentUserIdentity identity = resolve(jwt);
        String tokenEmail = jwt.getClaimAsString("email");
        boolean tokenEmailVerified = Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"));
        if (tokenEmail == null || tokenEmail.isBlank() || !tokenEmailVerified
            || !EmailNormalizer.canonical(tokenEmail).equals(EmailNormalizer.canonical(identity.email()))) {
            // Sin los correos en el log: solo el hecho.
            log.warn("El correo del JWT no coincide con el perfil de User Service: userId={}", identity.userId());
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, EMAIL_MISMATCH);
        }
        return identity;
    }

    private CurrentUserIdentity resolve(Jwt jwt) {
        UserResponse user;
        try {
            user = client.getCurrentUser("Bearer " + jwt.getTokenValue());
        } catch (StatusRuntimeException e) {
            throw translate(e.getStatus());
        }
        return toIdentity(user);
    }

    private Jwt authenticatedJwt() {
        Jwt jwt;
        try {
            jwt = authenticatedJwt.get();
        } catch (StatusRuntimeException e) {
            throw unauthenticated();
        }
        if (jwt == null || jwt.getTokenValue() == null || jwt.getTokenValue().isBlank()) {
            throw unauthenticated();
        }
        return jwt;
    }

    private static CurrentUserIdentity toIdentity(UserResponse user) {
        UUID userId = parseUserId(user.getId());

        if (user.getEmail().isBlank()
            || user.getStatus() == UserStatus.USER_STATUS_UNSPECIFIED
            || user.getStatus() == UserStatus.UNRECOGNIZED) {
            log.warn("User Service devolvió un perfil incompleto");
            throw internal();
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "La cuenta no se encuentra activa");
        }
        if (!user.getEmailVerified()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "Debe verificar su correo electrónico");
        }
        return new CurrentUserIdentity(userId, user.getEmail(), true);
    }

    private static UUID parseUserId(String id) {
        try {
            UUID userId = UUID.fromString(id);
            // UUID.fromString acepta formas abreviadas; se exige la forma canónica.
            if (userId.toString().equalsIgnoreCase(id)) return userId;
        } catch (IllegalArgumentException ignored) {
            // Se trata abajo.
        }
        log.warn("User Service devolvió un identificador de usuario inválido");
        throw internal();
    }

    /** Conserva la semántica del error remoto sin exponer detalles de infraestructura. */
    private static ServiceException translate(Status status) {
        return switch (status.getCode()) {
            case UNAUTHENTICATED -> unauthenticated();
            case PERMISSION_DENIED -> new ServiceException(ErrorCode.PERMISSION_DENIED,
                safeDescription(status, "No tiene permisos para realizar esta operación"));
            case NOT_FOUND -> new ServiceException(ErrorCode.NOT_FOUND,
                safeDescription(status, "Perfil de usuario no encontrado"));
            case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                "El servicio de usuarios no está disponible");
            case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                "El servicio de usuarios no respondió a tiempo");
            default -> {
                log.warn("Error inesperado de User Service: {}", status.getCode());
                yield internal();
            }
        };
    }

    /** Las descripciones de estos códigos provienen de ServiceException de User Service y son aptas para el cliente. */
    private static String safeDescription(Status status, String fallback) {
        String description = status.getDescription();
        return description == null || description.isBlank() ? fallback : description;
    }

    private static ServiceException unauthenticated() {
        return new ServiceException(ErrorCode.UNAUTHENTICATED, "Se requiere autenticación");
    }

    private static ServiceException internal() {
        return new ServiceException(ErrorCode.INTERNAL, "Error interno del servidor");
    }
}
