package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.client.KeycloakAccountClient;
import com.sanigest.user.dtos.AuthenticatedIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Cambio de contraseña del propio usuario. SaniGest no la guarda: la comprueba y la cambia Keycloak. */
@Service
public class PasswordService {

    private static final Logger log = LoggerFactory.getLogger(PasswordService.class);

    /** Igual que {@code passwordPolicy} del realm, que es quien decide; aquí solo da un mensaje claro. */
    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 128;

    private final UserService users;
    private final KeycloakAccountClient keycloak;

    public PasswordService(UserService users, KeycloakAccountClient keycloak) {
        this.users = users;
        this.keycloak = keycloak;
    }

    /** Sin transacción: las llamadas a Keycloak no deben retener una conexión de base de datos. */
    public void change(AuthenticatedIdentity identity, String currentPassword, String newPassword) {
        var user = users.getCurrentUser(identity);
        if (currentPassword.isEmpty() || currentPassword.length() > MAX_LENGTH) {
            throw invalid("currentPassword: La contraseña actual no es correcta");
        }
        if (newPassword.length() < MIN_LENGTH || newPassword.length() > MAX_LENGTH) {
            throw invalid("newPassword: Debe tener entre " + MIN_LENGTH + " y " + MAX_LENGTH + " caracteres");
        }
        if (newPassword.equals(currentPassword)) {
            throw invalid("newPassword: Debe ser distinta de la actual");
        }
        keycloak.changePassword(identity.subject(), currentPassword, newPassword);
        log.info("Contraseña cambiada userId={}", user.id());
    }

    private static ServiceException invalid(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
