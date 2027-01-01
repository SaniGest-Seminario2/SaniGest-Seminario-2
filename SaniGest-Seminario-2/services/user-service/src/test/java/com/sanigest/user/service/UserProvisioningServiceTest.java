package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.IdentityAuditEvent;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.IdentityAuditAction;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.IdentityAuditEventRepository;
import com.sanigest.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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

    private static final Instant ISSUED_AT = Instant.parse("2026-01-01T12:00:00Z");

    @Mock
    private UserRepository repository;

    @Mock
    private IdentityAuditEventRepository auditRepository;

    private UserProvisioningService service;

    @BeforeEach
    void setUp() {
        service = new UserProvisioningService(repository, auditRepository,
                Clock.fixed(Instant.parse("2026-01-01T12:00:05Z"), ZoneOffset.UTC));
    }

    private AuthenticatedIdentity validIdentity() {
        return new AuthenticatedIdentity(
                ISSUER,
                SUBJECT,
                FIRST_NAME,
                LAST_NAME,
                EMAIL,
                true,
                    ISSUED_AT);
    }

    private User activeUser() {
        User user = new User(
                ISSUER,
                SUBJECT,
                FIRST_NAME,
                LAST_NAME,
                EMAIL,
                true);
        // JPA assigns the UUID when persisting; in the unit tests it is set so that it can be audited.
        org.springframework.test.util.ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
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

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(persistedUser));

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT))).thenReturn(1);

            // Act
            User result = service.provision(identity);

            // Assert
            assertThat(result).isSameAs(persistedUser);
            assertThat(result.getStatus())
                    .isEqualTo(UserStatus.ACTIVE);

            var ordered = inOrder(repository);

            ordered.verify(repository)
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            ordered.verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));

            ordered.verify(repository)
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should generate a UUID for the new user")
        void shouldGenerateUuidForNewUser() {
            // Arrange
            User persistedUser = activeUser();

            when(repository.findByIdentityForUpdate(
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
                    eq(EMAIL),
                    eq(ISSUED_AT));

            assertThat(idCaptor.getValue()).isNotNull();
            assertThat(idCaptor.getValue().version())
                    .isEqualTo(4);
        }

        @Test
        @DisplayName("Should return the persisted user after a concurrent insert")
        void shouldReturnPersistedUserAfterConcurrentInsert() {
            // Arrange
            User existingUser = activeUser();

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(existingUser));

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT))).thenReturn(0);

            // Act
            User result = service.provision(validIdentity());

            // Assert
            assertThat(result).isSameAs(existingUser);

            verify(repository, times(2))
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verify(repository, times(1)).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));
        }

        @Test
        @DisplayName("Should fail when the user cannot be found after insertion")
        void shouldFailWhenUserCannotBeFoundAfterInsertion() {
            // Arrange
            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.empty());

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.INTERNAL);

            verify(repository, times(2))
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));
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

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User result = service.provision(validIdentity());

            // Assert
            assertThat(result).isSameAs(existingUser);

            verify(repository)
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should reuse the same user on repeated provisioning")
        void shouldReuseSameUserOnRepeatedProvisioning() {
            // Arrange
            User existingUser = activeUser();

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User firstResult = service.provision(validIdentity());
            User secondResult = service.provision(validIdentity());

            // Assert
            assertThat(firstResult).isSameAs(secondResult);

            verify(repository, times(2))
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should synchronize Keycloak fields of an existing profile and audit only field names")
        void shouldSynchronizeExistingUserProfile() {
            // Arrange
            User existingUser = activeUser();

            AuthenticatedIdentity changedIdentity = new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    "Updated name",
                    "Updated surname",
                    "Updated@Example.com",
                    true,
                    ISSUED_AT);

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User result = service.provision(changedIdentity);

            // Assert
            assertThat(result.getFirstName()).isEqualTo("Updated name");
            assertThat(result.getLastName()).isEqualTo("Updated surname");
            assertThat(result.getEmail()).isEqualTo("updated@example.com");
            assertThat(result.getIdentitySyncedAt()).isEqualTo(ISSUED_AT);

            verify(repository).existsOtherWithEmail("updated@example.com", existingUser.getId());
            verify(repository).saveAndFlush(existingUser);

            ArgumentCaptor<IdentityAuditEvent> audit = ArgumentCaptor.forClass(IdentityAuditEvent.class);
            verify(auditRepository).save(audit.capture());
            assertThat(audit.getValue().getAction()).isEqualTo(IdentityAuditAction.EMAIL_CHANGED);
            assertThat(audit.getValue().getChangedFields()).isEqualTo("firstName,lastName,email");
            assertThat(audit.getValue().getTokenIssuedAt()).isEqualTo(ISSUED_AT);
        }

        @Test
        @DisplayName("Should ignore a token older than the last applied synchronization")
        void shouldIgnoreStaleToken() {
            // Arrange
            User existingUser = activeUser();
            existingUser.synchronizeIdentity("Nuevo", LAST_NAME, EMAIL, true, ISSUED_AT.plusSeconds(60));

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act
            User result = service.provision(validIdentity());

            // Assert
            assertThat(result.getFirstName()).isEqualTo("Nuevo");
            verify(repository).findByIdentityForUpdate(ISSUER, SUBJECT);
            verifyNoMoreInteractions(repository);
            verifyNoInteractions(auditRepository);
        }

        @Test
        @DisplayName("Should translate a unique-constraint race on the email into ALREADY_EXISTS")
        void shouldTranslateEmailUniqueViolation() {
            // Arrange
            User existingUser = activeUser();
            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));
            when(repository.saveAndFlush(existingUser))
                    .thenThrow(new DataIntegrityViolationException("duplicate key"));

            // Act & Assert
            assertServiceError(new AuthenticatedIdentity(ISSUER, SUBJECT, FIRST_NAME, LAST_NAME,
                    "otro@example.com", true, ISSUED_AT), ErrorCode.ALREADY_EXISTS);
            verifyNoInteractions(auditRepository);
        }

        @Test
        @DisplayName("Should reject an identity without iat")
        void shouldRejectIdentityWithoutIssuedAt() {
            assertServiceError(new AuthenticatedIdentity(ISSUER, SUBJECT, FIRST_NAME, LAST_NAME, EMAIL, true),
                    ErrorCode.UNAUTHENTICATED);
            verifyNoInteractions(repository);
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
                    true,
                    ISSUED_AT);

            User firstUser = activeUser();

            User secondUser = new User(
                    otherIssuer,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    "another@example.com",
                    true);

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(firstUser));

            when(repository.findByIdentityForUpdate(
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
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verify(repository)
                    .findByIdentityForUpdate(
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
                    true,
                    ISSUED_AT);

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
                    true,
                    ISSUED_AT);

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
                    false,
                    ISSUED_AT);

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
                    true,
                    ISSUED_AT);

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
                    true,
                    ISSUED_AT);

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
                    true,
                    ISSUED_AT);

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

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.of(existingUser));

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.PERMISSION_DENIED);

            verify(repository)
                    .findByIdentityForUpdate(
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

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(inactiveUser));

            // Act & Assert
            assertServiceError(
                    validIdentity(),
                    ErrorCode.PERMISSION_DENIED);

            verify(repository, times(2))
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));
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

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(
                    () -> service.provision(validIdentity())).isSameAs(failure);

            verify(repository)
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should propagate an unexpected integrity violation")
        void shouldPropagateIntegrityViolation() {
            // Arrange
            var failure = new DataIntegrityViolationException(
                    "Unique constraint violation");

            when(repository.findByIdentityForUpdate(
                    ISSUER, SUBJECT)).thenReturn(Optional.empty());

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT))).thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(
                    () -> service.provision(validIdentity())).isSameAs(failure);

            verify(repository)
                    .findByIdentityForUpdate(
                            ISSUER, SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));

            verifyNoMoreInteractions(repository);
        }

        @Test
        @DisplayName("Should reject an email belonging to another identity")
        void shouldRejectEmailBelongingToAnotherIdentity() {
            when(repository.findByIdentityForUpdate(
                    ISSUER,
                    SUBJECT)).thenReturn(Optional.empty());

            when(repository.insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT))).thenReturn(0);

            when(repository.existsByCanonicalEmail(EMAIL))
                    .thenReturn(true);

            assertServiceError(
                    validIdentity(),
                    ErrorCode.ALREADY_EXISTS);

            verify(repository, times(2))
                    .findByIdentityForUpdate(
                            ISSUER,
                            SUBJECT);

            verify(repository).insertIfAbsent(
                    any(UUID.class),
                    eq(ISSUER),
                    eq(SUBJECT),
                    eq(FIRST_NAME),
                    eq(LAST_NAME),
                    eq(EMAIL),
                    eq(ISSUED_AT));

            verify(repository).existsByCanonicalEmail(EMAIL);

            verifyNoMoreInteractions(repository);
        }
    }
}
