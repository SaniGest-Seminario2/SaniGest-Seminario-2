package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.client.KeycloakAccountClient;
import com.sanigest.user.dtos.AuthenticatedIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Change of the user's own password. SaniGest does not store it: Keycloak checks it and changes it. */
@Service
public class PasswordService {

    private static final Logger log = LoggerFactory.getLogger(PasswordService.class);

    /** Same as the realm's {@code passwordPolicy}, which is the one that decides; here it only gives a clear message. */
    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 128;

    private final UserService users;
    private final KeycloakAccountClient keycloak;

    public PasswordService(UserService users, KeycloakAccountClient keycloak) {
        this.users = users;
        this.keycloak = keycloak;
    }

    /** Without a transaction: the calls to Keycloak must not hold a database connection. */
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
