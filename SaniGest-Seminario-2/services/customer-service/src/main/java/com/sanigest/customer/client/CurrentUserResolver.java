package com.sanigest.customer.client;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.customer.dtos.CurrentUserIdentity;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Resuelve el UUID interno del usuario del JWT con {@code GetCurrentUser} de User Service, que exige correo verificado
 * y estado {@code ACTIVE}. Nunca usa el {@code sub} de Keycloak como identificador.
 * <p>
 * Llamada remota bloqueante con deadline: invocarla antes de abrir una transacción.
 */
@Component
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);

    private final UserServiceClient client;

    public CurrentUserResolver(UserServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /** @param authorization header {@code Bearer <jwt>} ya validado por el interceptor gRPC */
    public CurrentUserIdentity resolve(String authorization) {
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
