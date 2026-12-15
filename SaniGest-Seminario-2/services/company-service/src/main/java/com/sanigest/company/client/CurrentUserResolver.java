package com.sanigest.company.client;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.Objects;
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
 */
@Component
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);

    static final String EMAIL_MISMATCH =
        "El correo de su sesión no coincide con su perfil. Cierre sesión e inicie sesión nuevamente";

    private final UserServiceClient client;
    private final Supplier<Jwt> authenticatedJwt;

    @Autowired
    public CurrentUserResolver(UserServiceClient client) {
        this(client, GrpcSecurityContext::getJwt);
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> authenticatedJwt) {
        this.client = Objects.requireNonNull(client, "client");
        this.authenticatedJwt = Objects.requireNonNull(authenticatedJwt, "authenticatedJwt");
    }

    public CurrentUserIdentity resolve() {
        return resolve(authenticatedJwt());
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
