package com.sanigest.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.client.KeycloakAccountClient;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.dtos.UserResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PasswordServiceTest {

    private static final AuthenticatedIdentity IDENTITY =
        new AuthenticatedIdentity("issuer", "subject", "Ana", "Pérez", "ana@example.com", true);

    private final UserService users = mock(UserService.class);
    private final KeycloakAccountClient keycloak = mock(KeycloakAccountClient.class);
    private final PasswordService service = new PasswordService(users, keycloak);

    @Test
    void changesThePasswordOfTheAuthenticatedSubject() {
        when(users.getCurrentUser(IDENTITY)).thenReturn(mock(UserResponse.class));
        service.change(IDENTITY, "actual-123456", " nueva-123456 ");
        verify(keycloak).changePassword("subject", "actual-123456", " nueva-123456 ");
    }

    @ParameterizedTest
    @CsvSource({"'',nueva-123456,currentPassword", "actual-123456,corta,newPassword",
        "actual-123456,actual-123456,newPassword"})
    void rejectsInvalidPasswordsBeforeCallingKeycloak(String current, String next, String field) {
        assertThatThrownBy(() -> service.change(IDENTITY, current, next))
            .isInstanceOfSatisfying(ServiceException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT);
                assertThat(exception.getMessage()).startsWith(field + ": ");
            });
        verifyNoInteractions(keycloak);
    }

    @Test
    void anInactiveAccountCannotChangeIt() {
        when(users.getCurrentUser(IDENTITY)).thenThrow(CommonErrors.accountInactive());
        assertThatThrownBy(() -> service.change(IDENTITY, "actual-123456", "nueva-123456"))
            .isInstanceOf(ServiceException.class);
        verifyNoInteractions(keycloak);
    }
}
