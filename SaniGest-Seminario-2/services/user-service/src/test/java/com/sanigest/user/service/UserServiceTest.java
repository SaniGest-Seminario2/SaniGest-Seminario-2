package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.dtos.UserResponse;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.UserRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("User Service")
class UserServiceTest {

    private static final UUID USER_ID =
        UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private static final UUID SECOND_USER_ID =
        UUID.fromString("550e8400-e29b-41d4-a716-446655440001");

    private static final String ISSUER =
        "http://localhost:8080/realms/sanigest";

    private static final String SUBJECT =
        "keycloak-user-001";

    private static final String FIRST_NAME = "Juan";
    private static final String LAST_NAME = "Perez";
    private static final String EMAIL = "juan@example.com";

    private static final Instant CREATED_AT =
        Instant.parse("2026-12-14T12:00:00Z");

    private static final Instant UPDATED_AT =
        Instant.parse("2026-12-14T13:00:00Z");

    @Mock
    private UserRepository repository;

    @Mock
    private UserProvisioningService provisioningService;

    @InjectMocks
    private UserService service;

    private AuthenticatedIdentity validIdentity() {
        return new AuthenticatedIdentity(
            ISSUER,
            SUBJECT,
            FIRST_NAME,
            LAST_NAME,
            EMAIL,
            true
        );
    }

    private User mockUser(UUID id, UserStatus status) {
        User user = mock(User.class);

        when(user.getId()).thenReturn(id);
        when(user.getFirstName()).thenReturn(FIRST_NAME);
        when(user.getLastName()).thenReturn(LAST_NAME);
        when(user.getEmail()).thenReturn(EMAIL);
        when(user.getPhone()).thenReturn("8095550100");

        when(user.getAvatarUrl()).thenReturn(
            "https://example.com/avatar.png"
        );

        when(user.getEmailVerified()).thenReturn(true);
        when(user.getStatus()).thenReturn(status);
        when(user.getCreatedAt()).thenReturn(CREATED_AT);
        when(user.getUpdatedAt()).thenReturn(UPDATED_AT);

        return user;
    }

    private void assertUserResponse(
        UserResponse response,
        UUID expectedId,
        UserStatus expectedStatus
    ) {
        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(expectedId);
        assertThat(response.firstName()).isEqualTo(FIRST_NAME);
        assertThat(response.lastName()).isEqualTo(LAST_NAME);
        assertThat(response.email()).isEqualTo(EMAIL);
        assertThat(response.phone()).isEqualTo("8095550100");

        assertThat(response.avatarUrl())
            .isEqualTo("https://example.com/avatar.png");

        assertThat(response.emailVerified()).isTrue();
        assertThat(response.status()).isEqualTo(expectedStatus);
        assertThat(response.createdAt()).isEqualTo(CREATED_AT);
        assertThat(response.updatedAt()).isEqualTo(UPDATED_AT);
    }

    private void assertCurrentUserError(
        AuthenticatedIdentity identity,
        ErrorCode expectedCode
    ) {
        assertThatThrownBy(() -> service.getCurrentUser(identity))
            .isInstanceOfSatisfying(
                ServiceException.class,
                exception -> assertThat(exception.getCode())
                    .isEqualTo(expectedCode)
            );
    }

    @Nested
    @DisplayName("Bootstrap user")
    class BootstrapTests {

        @Test
        @DisplayName("Should bootstrap a user and return its response")
        void shouldBootstrapUser() {
            // Arrange
            AuthenticatedIdentity identity = validIdentity();

            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(provisioningService.provision(identity))
                .thenReturn(user);

            // Act
            UserResponse response = service.bootstrap(identity);

            // Assert
            assertUserResponse(
                response,
                USER_ID,
                UserStatus.ACTIVE
            );

            verify(provisioningService).provision(identity);
            verifyNoMoreInteractions(provisioningService);
            verifyNoInteractions(repository);
        }

        @Test
        @DisplayName("Should propagate provisioning errors")
        void shouldPropagateProvisioningErrors() {
            // Arrange
            AuthenticatedIdentity identity = validIdentity();

            ServiceException failure = new ServiceException(
                ErrorCode.PERMISSION_DENIED,
                "Account is not active"
            );

            when(provisioningService.provision(identity))
                .thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(() -> service.bootstrap(identity))
                .isSameAs(failure);

            verify(provisioningService).provision(identity);
            verifyNoInteractions(repository);
        }
    }

    @Nested
    @DisplayName("Get user by ID")
    class GetByIdTests {

        @Test
        @DisplayName("Should return an existing user by UUID")
        void shouldReturnUserById() {
            // Arrange
            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findById(USER_ID))
                .thenReturn(Optional.of(user));

            // Act
            UserResponse response = service.getById(USER_ID);

            // Assert
            assertUserResponse(
                response,
                USER_ID,
                UserStatus.ACTIVE
            );

            verify(repository).findById(USER_ID);
            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should return NOT_FOUND for a missing user")
        void shouldRejectMissingUser() {
            // Arrange
            when(repository.findById(USER_ID))
                .thenReturn(Optional.empty());

            // Act & Assert
            assertThatThrownBy(() -> service.getById(USER_ID))
                .isInstanceOfSatisfying(
                    ServiceException.class,
                    exception -> assertThat(exception.getCode())
                        .isEqualTo(ErrorCode.NOT_FOUND)
                );

            verify(repository).findById(USER_ID);
            verifyNoInteractions(provisioningService);
        }

        @ParameterizedTest
        @EnumSource(
            value = UserStatus.class,
            names = {
                "PENDING_VERIFICATION",
                "SUSPENDED",
                "DEACTIVATED"
            }
        )
        @DisplayName("Should allow internal lookup of non-active users")
        void shouldReturnNonActiveUserById(UserStatus status) {
            // Arrange
            User user = mockUser(USER_ID, status);

            when(repository.findById(USER_ID))
                .thenReturn(Optional.of(user));

            // Act
            UserResponse response = service.getById(USER_ID);

            // Assert
            assertUserResponse(
                response,
                USER_ID,
                status
            );

            verify(repository).findById(USER_ID);
            verifyNoInteractions(provisioningService);
        }
    }

    @Nested
    @DisplayName("Get users by IDs")
    class GetByIdsTests {

        @Test
        @DisplayName("Should return multiple users")
        void shouldReturnMultipleUsers() {
            // Arrange
            List<UUID> userIds = List.of(
                USER_ID,
                SECOND_USER_ID
            );

            User firstUser = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            User secondUser = mockUser(
                SECOND_USER_ID,
                UserStatus.SUSPENDED
            );

            when(repository.findAllById(userIds))
                .thenReturn(List.of(firstUser, secondUser));

            // Act
            List<UserResponse> responses =
                service.getByIds(userIds);

            // Assert
            assertThat(responses).hasSize(2);

            assertThat(responses)
                .extracting(UserResponse::id)
                .containsExactlyInAnyOrder(
                    USER_ID,
                    SECOND_USER_ID
                );

            assertThat(responses)
                .extracting(UserResponse::status)
                .containsExactlyInAnyOrder(
                    UserStatus.ACTIVE,
                    UserStatus.SUSPENDED
                );

            verify(repository).findAllById(userIds);
            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should return an empty list when no IDs are supplied")
        void shouldReturnEmptyListForEmptyIds() {
            // Arrange
            List<UUID> userIds = List.of();

            when(repository.findAllById(userIds))
                .thenReturn(List.of());

            // Act
            List<UserResponse> responses =
                service.getByIds(userIds);

            // Assert
            assertThat(responses).isEmpty();

            verify(repository).findAllById(userIds);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should return only users that exist")
        void shouldReturnPartialResults() {
            // Arrange
            List<UUID> userIds = List.of(
                USER_ID,
                SECOND_USER_ID
            );

            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findAllById(userIds))
                .thenReturn(List.of(user));

            // Act
            List<UserResponse> responses =
                service.getByIds(userIds);

            // Assert
            assertThat(responses).hasSize(1);

            assertUserResponse(
                responses.getFirst(),
                USER_ID,
                UserStatus.ACTIVE
            );

            verify(repository).findAllById(userIds);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should return an empty list when no users exist")
        void shouldReturnEmptyListForMissingUsers() {
            // Arrange
            List<UUID> userIds = List.of(
                USER_ID,
                SECOND_USER_ID
            );

            when(repository.findAllById(userIds))
                .thenReturn(List.of());

            // Act
            List<UserResponse> responses =
                service.getByIds(userIds);

            // Assert
            assertThat(responses).isEmpty();

            verify(repository).findAllById(userIds);
            verifyNoInteractions(provisioningService);
        }
    }

    @Nested
    @DisplayName("Get user by identity")
    class GetByIdentityTests {

        @Test
        @DisplayName("Should return a user by issuer and subject")
        void shouldReturnUserByIdentity() {
            // Arrange
            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.of(user));

            // Act
            UserResponse response = service.getByIdentity(
                ISSUER,
                SUBJECT
            );

            // Assert
            assertUserResponse(
                response,
                USER_ID,
                UserStatus.ACTIVE
            );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should reject an unknown identity")
        void shouldRejectUnknownIdentity() {
            // Arrange
            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.empty());

            // Act & Assert
            assertThatThrownBy(
                () -> service.getByIdentity(ISSUER, SUBJECT)
            ).isInstanceOfSatisfying(
                ServiceException.class,
                exception -> assertThat(exception.getCode())
                    .isEqualTo(ErrorCode.NOT_FOUND)
            );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should distinguish identities with different issuers")
        void shouldDistinguishDifferentIssuers() {
            // Arrange
            String secondIssuer =
                "https://identity.example.com/realms/external";

            User firstUser = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            User secondUser = mockUser(
                SECOND_USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.of(firstUser));

            when(repository.findByIdentityIssuerAndIdentitySubject(
                secondIssuer,
                SUBJECT
            )).thenReturn(Optional.of(secondUser));

            // Act
            UserResponse firstResponse = service.getByIdentity(
                ISSUER,
                SUBJECT
            );

            UserResponse secondResponse = service.getByIdentity(
                secondIssuer,
                SUBJECT
            );

            // Assert
            assertThat(firstResponse.id())
                .isEqualTo(USER_ID);

            assertThat(secondResponse.id())
                .isEqualTo(SECOND_USER_ID);

            assertThat(firstResponse.id())
                .isNotEqualTo(secondResponse.id());

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    secondIssuer,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }
    }

    @Nested
    @DisplayName("Get current authenticated user")
    class GetCurrentUserTests {

        @Test
        @DisplayName("Should return the authenticated active user")
        void shouldReturnCurrentActiveUser() {
            // Arrange
            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.of(user));

            // Act
            UserResponse response =
                service.getCurrentUser(validIdentity());

            // Assert
            assertUserResponse(
                response,
                USER_ID,
                UserStatus.ACTIVE
            );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should reject an identity without an internal profile")
        void shouldRejectMissingInternalProfile() {
            // Arrange
            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.empty());

            // Act & Assert
            assertCurrentUserError(
                validIdentity(),
                ErrorCode.NOT_FOUND
            );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should reject a null authenticated identity")
        void shouldRejectNullIdentity() {
            assertCurrentUserError(
                null,
                ErrorCode.UNAUTHENTICATED
            );

            verifyNoInteractions(
                repository,
                provisioningService
            );
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "   ", "\t"})
        @DisplayName("Should reject invalid issuers")
        void shouldRejectInvalidIssuer(String issuer) {
            AuthenticatedIdentity identity =
                new AuthenticatedIdentity(
                    issuer,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    true
                );

            assertCurrentUserError(
                identity,
                ErrorCode.UNAUTHENTICATED
            );

            verifyNoInteractions(
                repository,
                provisioningService
            );
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "   ", "\t"})
        @DisplayName("Should reject invalid subjects")
        void shouldRejectInvalidSubject(String subject) {
            AuthenticatedIdentity identity =
                new AuthenticatedIdentity(
                    ISSUER,
                    subject,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    true
                );

            assertCurrentUserError(
                identity,
                ErrorCode.UNAUTHENTICATED
            );

            verifyNoInteractions(
                repository,
                provisioningService
            );
        }

        @Test
        @DisplayName("Should reject an unverified authenticated email")
        void shouldRejectUnverifiedEmail() {
            AuthenticatedIdentity identity =
                new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    false
                );

            assertCurrentUserError(
                identity,
                ErrorCode.PERMISSION_DENIED
            );

            verifyNoInteractions(
                repository,
                provisioningService
            );
        }

        @ParameterizedTest
        @EnumSource(
            value = UserStatus.class,
            names = {
                "PENDING_VERIFICATION",
                "SUSPENDED",
                "DEACTIVATED"
            }
        )
        @DisplayName("Should reject non-active authenticated users")
        void shouldRejectNonActiveUser(UserStatus status) {
            // Arrange
            User user = mockUser(USER_ID, status);

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.of(user));

            // Act & Assert
            assertCurrentUserError(
                validIdentity(),
                ErrorCode.PERMISSION_DENIED
            );

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should propagate database connection failures")
        void shouldPropagateDatabaseFailure() {
            // Arrange
            var failure =
                new DataAccessResourceFailureException(
                    "Database unavailable"
                );

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenThrow(failure);

            // Act & Assert
            assertThatThrownBy(
                () -> service.getCurrentUser(validIdentity())
            ).isSameAs(failure);

            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }

        @Test
        @DisplayName("Should not provision or modify a user during lookup")
        void shouldNotModifyUserDuringLookup() {
            // Arrange
            User user = mockUser(
                USER_ID,
                UserStatus.ACTIVE
            );

            when(repository.findByIdentityIssuerAndIdentitySubject(
                ISSUER,
                SUBJECT
            )).thenReturn(Optional.of(user));

            // Act
            service.getCurrentUser(validIdentity());

            // Assert
            verify(repository)
                .findByIdentityIssuerAndIdentitySubject(
                    ISSUER,
                    SUBJECT
                );

            verifyNoMoreInteractions(repository);
            verifyNoInteractions(provisioningService);
        }
    }
}
