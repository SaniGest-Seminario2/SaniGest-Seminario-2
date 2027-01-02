package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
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
            throw invalidArgument("currentPassword: wrongPassword");
        }
        if (newPassword.length() < MIN_LENGTH || newPassword.length() > MAX_LENGTH) {
            throw invalidArgument("newPassword: charactersBetween(min=" + MIN_LENGTH + "|max=" + MAX_LENGTH + ")");
        }
        if (newPassword.equals(currentPassword)) {
            throw invalidArgument("newPassword: passwordUnchanged");
        }
        keycloak.changePassword(identity.subject(), currentPassword, newPassword);
        log.info("Password changed userId={}", user.id());
    }

    private static ServiceException invalidArgument(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
