package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.UserRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;

import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("User Provisioning Service")
class UserProvisioningServiceTest {

    private static final String ISSUER = "http://localhost:8080/realms/sanigest";

    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";

    private static final String FIRST_NAME = "Juan";
    private static final String LAST_NAME = "Perez";
    private static final String EMAIL = "juan@example.com";

    @Mock
    private UserRepository repository;

    @InjectMocks
    private UserProvisioningService service;

    private AuthenticatedIdentity validIdentity() {
        return new AuthenticatedIdentity(
                ISSUER,
                SUBJECT,
                FIRST_NAME,
                LAST_NAME,
                EMAIL,
                true);
    }

    private User activeUser() {
        return new User(
                ISSUER,
                SUBJECT,
                FIRST_NAME,
                LAST_NAME,
                EMAIL,
                true);
    }

    private void assertServiceError(
            AuthenticatedIdentity identity,
            ErrorCode expectedCode) {
        assertThatThrownBy(() -> service.provision(identity))
                .isInstanceOfSatisfying(
                        ServiceException.class,
                        exception -> assertThat(exception.getCode())
                                .isEqualTo(expectedCode));
    }

    @Nested
    @DisplayName("New user provisioning")
    class NewUserProvisioningTests {

        @Test
        @DisplayName("Should provision a new authenticated user")
        void shouldProvisionNewUser() {
            // Arrange
            AuthenticatedIdentity identity = validIdentity();
            User persistedUser = activeUser();

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(persistedUser));

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL))).thenReturn(1);

            // Act
            User result = service.provision(identity);

            // Assert
            assertThat(result).isSameAs(persistedUser);
            assertThat(result.getStatus())
                    .isEqualTo(UserStatus.ACTIVE);

            var ordered = inOrder(repository);

            ordered.verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            ordered.verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));

            ordered.verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should generate a UUID for the new user")
        void shouldGenerateUuidForNewUser() {
            // Arrange
            User persistedUser = activeUser();

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(persistedUser));

            ArgumentCaptor<UUID> idCaptor = ArgumentCaptor.forClass(UUID.class);

            // Act
            service.provision(validIdentity());

            // Assert
            verify(repository).insertIfAbsent(
                    idCaptor.capture(),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));

            assertThat(idCaptor.getValue()).isNotNull();
            assertThat(idCaptor.getValue().version())
                    .isEqualTo(4);
        }

        @Test
        @DisplayName("Should return the persisted user after a concurrent insert")
        void shouldReturnPersistedUserAfterConcurrentInsert() {
            // Arrange
            User existingUser = activeUser();

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(existingUser));

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL))).thenReturn(0);

            // Act
            User result = service.provision(validIdentity());

            // Assert
            assertThat(result).isSameAs(existingUser);

            verify(repository, times(2))
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verify(repository, times(1)).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));
        }

        @Test
        @DisplayName("Should fail when the user cannot be found after insertion")
        void shouldFailWhenUserCannotBeFoundAfterInsertion() {
            // Arrange
            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.empty());

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.INTERNAL);

            verify(repository, times(2))
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));
        }
    }

    @Nested
    @DisplayName("Existing user provisioning")
    class ExistingUserProvisioningTests {

        @Test
        @DisplayName("Should return an existing active user")
        void shouldReturnExistingActiveUser() {
            // Arrange
            User existingUser = activeUser();

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User result = service.provision(validIdentity());

            // Assert
            assertThat(result).isSameAs(existingUser);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should reuse the same user on repeated provisioning")
        void shouldReuseSameUserOnRepeatedProvisioning() {
            // Arrange
            User existingUser = activeUser();

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User firstResult = service.provision(validIdentity());
            User secondResult = service.provision(validIdentity());

            // Assert
            assertThat(firstResult).isSameAs(secondResult);

            verify(repository, times(2))
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should not overwrite an existing user profile")
        void shouldNotOverwriteExistingUserProfile() {
            // Arrange
            User existingUser = activeUser();

            AuthenticatedIdentity changedIdentity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    "Updated name",
                    "Updated surname",
                    "updated@example.com",
                    true);

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User result = service.provision(changedIdentity);

            // Assert
            assertThat(result.getFirstName())
                    .isEqualTo(FIRST_NAME);

            assertThat(result.getLastName())
                    .isEqualTo(LAST_NAME);

            assertThat(result.getEmail())
                    .isEqualTo(EMAIL);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should distinguish identities from different issuers")
        void shouldDistinguishDifferentIssuers() {
            // Arrange
            String otherIssuer = "https://identity.example.com/realms/external";

            AuthenticatedIdentity otherIdentity = new AuthenticatedIdentity(
                    otherIssuer,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    "another@example.com",
                    true);

            User firstUser = activeUser();

            User secondUser = new User(
                    otherIssuer,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    "another@example.com",
                    true);

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(firstUser));

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    otherIssuer, SUBJECT)).thenReturn(Optional.of(secondUser));

            // Act
            User firstResult = service.provision(validIdentity());
            User secondResult = service.provision(otherIdentity);

            // Assert
            assertThat(firstResult)
                    .isNotSameAs(secondResult);

            assertThat(firstResult.getEmail())
                    .isEqualTo(EMAIL);

            assertThat(secondResult.getEmail())
                    .isEqualTo("another@example.com");

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            otherIssuer, SUBJECT);

            verifyNoMoreInteractions(repository);
        }
    }

    @Nested
    @DisplayName("Identity validation")
    class IdentityValidationTests {

        @Test
        @DisplayName("Should reject a null identity")
        void shouldRejectNullIdentity() {
            assertServiceError(
                    null,
                    ErrorCode.UNAUTHENTICATED);

            verifyNoInteractions(repository);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { " ", "   ", "\t" })
        @DisplayName("Should reject an invalid issuer")
        void shouldRejectInvalidIssuer(String issuer) {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    issuer,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    true);

            assertServiceError(
                    identity,
                    ErrorCode.UNAUTHENTICATED);

            verifyNoInteractions(repository);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { " ", "   ", "\t" })
        @DisplayName("Should reject an invalid subject")
        void shouldRejectInvalidSubject(String subject) {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    ISSUER,
                    subject,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    true);

            assertServiceError(
                    identity,
                    ErrorCode.UNAUTHENTICATED);

            verifyNoInteractions(repository);
        }

        @Test
        @DisplayName("Should reject an unverified email")
        void shouldRejectUnverifiedEmail() {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    false);

            assertServiceError(
                    identity,
                    ErrorCode.PERMISSION_DENIED);

            verifyNoInteractions(repository);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { " ", "   ", "\t" })
        @DisplayName("Should reject an invalid first name")
        void shouldRejectInvalidFirstName(String firstName) {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    firstName,
                    LAST_NAME,
                    EMAIL,
                    true);

            assertServiceError(
                    identity,
                    ErrorCode.INVALID_ARGUMENT);

            verifyNoInteractions(repository);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { " ", "   ", "\t" })
        @DisplayName("Should reject an invalid last name")
        void shouldRejectInvalidLastName(String lastName) {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    lastName,
                    EMAIL,
                    true);

            assertServiceError(
                    identity,
                    ErrorCode.INVALID_ARGUMENT);

            verifyNoInteractions(repository);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { " ", "   ", "\t" })
        @DisplayName("Should reject a missing or blank email")
        void shouldRejectInvalidEmail(String email) {
            AuthenticatedIdentity identity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    email,
                    true);

            assertServiceError(
                    identity,
                    ErrorCode.INVALID_ARGUMENT);

            verifyNoInteractions(repository);
        }
    }

    @Nested
    @DisplayName("User status validation")
    class UserStatusValidationTests {

        @ParameterizedTest
        @EnumSource(value = UserStatus.class, names = {
                "PENDING_VERIFICATION",
                "SUSPENDED",
                "DEACTIVATED"
        })
        @DisplayName("Should reject an existing non-active user")
        void shouldRejectNonActiveUser(UserStatus status) {
            // Arrange
            User existingUser = mock(User.class);

            when(existingUser.getStatus())
                    .thenReturn(status);

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.PERMISSION_DENIED);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should reject an inactive user found after insertion")
        void shouldRejectInactiveUserFoundAfterInsertion() {
            // Arrange
            User inactiveUser = mock(User.class);

            when(inactiveUser.getStatus())
                    .thenReturn(UserStatus.SUSPENDED);

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(inactiveUser));

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.PERMISSION_DENIED);

            verify(repository, times(2))
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));
        }
    }

    @Nested
    @DisplayName("Persistence failures")
    class PersistenceFailureTests {

        @Test
        @DisplayName("Should propagate a repository connection failure")
        void shouldPropagateRepositoryConnectionFailure() {
            // Arrange
            var failure = new DataAccessResourceFailureException(
                    "Database unavailable");

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(
                    () -> service.provision(validIdentity())).isSameAs(failure);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should propagate an unexpected integrity violation")
        void shouldPropagateIntegrityViolation() {
            // Arrange
            var failure = new DataIntegrityViolationException(
                    "Unique constraint violation");

            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER, SUBJECT)).thenReturn(Optional.empty());

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL))).thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(
                    () -> service.provision(validIdentity())).isSameAs(failure);

            verify(repository)
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should reject an email belonging to another identity")
        void shouldRejectEmailBelongingToAnotherIdentity() {
            when(repository.findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT)).thenReturn(Optional.empty());

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL))).thenReturn(0);

            when(repository.existsByEmail(EMAIL))
                    .thenReturn(true);

            assertServiceError(
                    validIdentity(),
                    ErrorCode.ALREADY_EXISTS);

            verify(repository, times(2))
                    .findByIdentityIssuerAndIdentitySubject(
                            ISSUER,
                            SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL));

            verify(repository).existsByEmail(EMAIL);

            verifyNoMoreInteractions(repository);
        }
    }
}
