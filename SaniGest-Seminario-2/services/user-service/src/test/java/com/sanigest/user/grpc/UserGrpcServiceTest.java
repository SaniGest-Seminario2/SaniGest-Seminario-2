package com.sanigest.user.grpc;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UpdateCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import com.sanigest.security.grpc.GrpcTestContext;

import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.services.UserService;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("User gRPC Service")
class UserGrpcServiceTest {

    private static final UUID USER_ID =
        UUID.fromString(
            "550e8400-e29b-41d4-a716-446655440000"
        );

    private static final String ISSUER =
        "http://localhost:8080/realms/sanigest";

    private static final String SUBJECT =
        "keycloak-user-001";

    private static final String FIRST_NAME = "Juan";
    private static final String LAST_NAME = "Perez";
    private static final String EMAIL = "juan@example.com";

    private static final Instant ISSUED_AT = Instant.parse("2026-01-01T12:00:00Z");

    private static final Instant CREATED_AT =
        Instant.parse("2026-12-14T12:00:00Z");

    private static final Instant UPDATED_AT =
        Instant.parse("2026-12-14T13:00:00Z");

    @Mock
    private UserService service;

    @Mock
    private StreamObserver<UserResponse> observer;

    @InjectMocks
    private UserGrpcService grpcService;

    private Jwt.Builder jwtBuilder() {
        return Jwt.withTokenValue("test-access-token")
            .header("alg", "RS256")
            .issuer(ISSUER)
            .subject(SUBJECT)
            .issuedAt(ISSUED_AT)
            .expiresAt(ISSUED_AT.plusSeconds(900))
            .claim("given_name", FIRST_NAME)
            .claim("family_name", LAST_NAME)
            .claim("email", EMAIL);
    }

    private Jwt validJwt() {
        return jwtBuilder()
            .claim("email_verified", true)
            .build();
    }

    private AuthenticatedIdentity validIdentity() {
        return new AuthenticatedIdentity(
            ISSUER,
            SUBJECT,
            FIRST_NAME,
            LAST_NAME,
            EMAIL,
            true,
            ISSUED_AT
        );
    }

    private com.sanigest.user.dtos.UserResponse
        applicationResponse() {

        return new com.sanigest.user.dtos.UserResponse(
            USER_ID,
            FIRST_NAME,
            LAST_NAME,
            EMAIL,
            null,
            null,
            true,
            null,
            UserStatus.ACTIVE,
            CREATED_AT,
            UPDATED_AT
        );
    }

    private void bootstrap(Jwt jwt) {
        GrpcTestContext.runWithJwt(
            jwt,
            () -> grpcService.bootstrapUser(
                BootstrapUserRequest.getDefaultInstance(),
                observer
            )
        );
    }

    private void getCurrentUser(Jwt jwt) {
        GrpcTestContext.runWithJwt(
            jwt,
            () -> grpcService.getCurrentUser(
                GetCurrentUserRequest.getDefaultInstance(),
                observer
            )
        );
    }

    private void invoke(
        boolean bootstrapOperation,
        Jwt jwt
    ) {
        if (bootstrapOperation) {
            bootstrap(jwt);
        } else {
            getCurrentUser(jwt);
        }
    }

    private void stubFailure(
        boolean bootstrapOperation,
        RuntimeException failure
    ) {
        if (bootstrapOperation) {
            when(service.bootstrap(
                any(AuthenticatedIdentity.class)
            )).thenThrow(failure);
        } else {
            when(service.getCurrentUser(
                any(AuthenticatedIdentity.class)
            )).thenThrow(failure);
        }
    }

    private void verifyServiceInvocation(
        boolean bootstrapOperation,
        AuthenticatedIdentity identity
    ) {
        if (bootstrapOperation) {
            verify(service).bootstrap(identity);
        } else {
            verify(service).getCurrentUser(identity);
        }

        verifyNoMoreInteractions(service);
    }

    private UserResponse captureSuccessfulResponse() {
        ArgumentCaptor<UserResponse> captor =
            ArgumentCaptor.forClass(UserResponse.class);

        var ordered = inOrder(observer);

        ordered.verify(observer).onNext(captor.capture());
        ordered.verify(observer).onCompleted();

        verify(observer, never()).onError(any());
        verifyNoMoreInteractions(observer);

        return captor.getValue();
    }

    private StatusRuntimeException captureError(
        Status.Code expectedCode
    ) {
        ArgumentCaptor<Throwable> captor =
            ArgumentCaptor.forClass(Throwable.class);

        verify(observer).onError(captor.capture());
        verify(observer, never()).onNext(any());
        verify(observer, never()).onCompleted();

        verifyNoMoreInteractions(observer);

        assertThat(captor.getValue())
            .isInstanceOf(StatusRuntimeException.class);

        StatusRuntimeException exception =
            (StatusRuntimeException) captor.getValue();

        assertThat(exception.getStatus().getCode())
            .isEqualTo(expectedCode);

        return exception;
    }

    private void assertResponse(UserResponse response) {
        assertThat(response.getId())
            .isEqualTo(USER_ID.toString());

        assertThat(response.getFirstName())
            .isEqualTo(FIRST_NAME);

        assertThat(response.getLastName())
            .isEqualTo(LAST_NAME);

        assertThat(response.getEmail())
            .isEqualTo(EMAIL);

        assertThat(response.getEmailVerified()).isTrue();

        assertThat(response.getStatus())
            .isEqualTo(
                com.sanigest.contract.user.v1.UserStatus.ACTIVE
            );

        assertThat(response.hasPhone()).isFalse();
        assertThat(response.hasAvatarUrl()).isFalse();

        assertThat(response.hasCreatedAt()).isTrue();
        assertThat(response.hasUpdatedAt()).isTrue();

        assertThat(response.getCreatedAt().getSeconds())
            .isEqualTo(CREATED_AT.getEpochSecond());

        assertThat(response.getUpdatedAt().getSeconds())
            .isEqualTo(UPDATED_AT.getEpochSecond());
    }

    @Nested
    @DisplayName("Successful gRPC operations")
    class SuccessfulOperationTests {

        @Test
        @DisplayName("Should bootstrap the authenticated user")
        void shouldBootstrapAuthenticatedUser() {
            // Arrange
            when(service.bootstrap(validIdentity()))
                .thenReturn(applicationResponse());

            // Act
            bootstrap(validJwt());

            // Assert
            UserResponse response =
                captureSuccessfulResponse();

            assertResponse(response);

            verifyServiceInvocation(
                true,
                validIdentity()
            );
        }

        @Test
        @DisplayName("Should return the current authenticated user")
        void shouldReturnCurrentAuthenticatedUser() {
            // Arrange
            when(service.getCurrentUser(validIdentity()))
                .thenReturn(applicationResponse());

            // Act
            getCurrentUser(validJwt());

            // Assert
            UserResponse response =
                captureSuccessfulResponse();

            assertResponse(response);

            verifyServiceInvocation(
                false,
                validIdentity()
            );
        }

        @Test
        @DisplayName("Should update only the authenticated user's phone")
        void shouldUpdateCurrentUser() {
            when(service.updateCurrentUser(validIdentity(), "809-555-0100", null)).thenReturn(applicationResponse());

            GrpcTestContext.runWithJwt(validJwt(), () -> grpcService.updateCurrentUser(
                UpdateCurrentUserRequest.newBuilder().setPhone("809-555-0100").build(), observer));

            assertResponse(captureSuccessfulResponse());
        }
    }

    @Nested
    @DisplayName("Authenticated identity extraction")
    class IdentityExtractionTests {

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should extract all JWT identity claims")
        void shouldExtractJwtClaims(
            boolean bootstrapOperation
        ) {
            // Arrange
            if (bootstrapOperation) {
                when(service.bootstrap(
                    any(AuthenticatedIdentity.class)
                )).thenReturn(applicationResponse());
            } else {
                when(service.getCurrentUser(
                    any(AuthenticatedIdentity.class)
                )).thenReturn(applicationResponse());
            }

            ArgumentCaptor<AuthenticatedIdentity> captor =
                ArgumentCaptor.forClass(
                    AuthenticatedIdentity.class
                );

            // Act
            invoke(bootstrapOperation, validJwt());

            // Assert
            if (bootstrapOperation) {
                verify(service).bootstrap(captor.capture());
            } else {
                verify(service).getCurrentUser(captor.capture());
            }

            AuthenticatedIdentity identity =
                captor.getValue();

            assertThat(identity.issuer()).isEqualTo(ISSUER);
            assertThat(identity.subject()).isEqualTo(SUBJECT);

            assertThat(identity.firstName())
                .isEqualTo(FIRST_NAME);

            assertThat(identity.lastName())
                .isEqualTo(LAST_NAME);

            assertThat(identity.email()).isEqualTo(EMAIL);
            assertThat(identity.emailVerified()).isTrue();

            captureSuccessfulResponse();

            verifyNoMoreInteractions(service);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should propagate an unverified email claim")
        void shouldPropagateUnverifiedEmailClaim(
            boolean bootstrapOperation
        ) {
            // Arrange
            Jwt jwt = jwtBuilder()
                .claim("email_verified", false)
                .build();

            stubFailure(
                bootstrapOperation,
                new ServiceException(
                    ErrorCode.PERMISSION_DENIED,
                    "Debes verificar tu correo electrónico"
                )
            );

            // Act
            invoke(bootstrapOperation, jwt);

            // Assert
            verifyServiceInvocation(
                bootstrapOperation,
                new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    false,
                    ISSUED_AT
                )
            );

            captureError(Status.Code.PERMISSION_DENIED);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should treat missing email_verified as false")
        void shouldTreatMissingEmailVerifiedAsFalse(
            boolean bootstrapOperation
        ) {
            // Arrange
            Jwt jwt = jwtBuilder().build();

            stubFailure(
                bootstrapOperation,
                new ServiceException(
                    ErrorCode.PERMISSION_DENIED,
                    "Debes verificar tu correo electrónico"
                )
            );

            // Act
            invoke(bootstrapOperation, jwt);

            // Assert
            verifyServiceInvocation(
                bootstrapOperation,
                new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    FIRST_NAME,
                    LAST_NAME,
                    EMAIL,
                    false,
                    ISSUED_AT
                )
            );

            captureError(Status.Code.PERMISSION_DENIED);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should propagate absent profile claims")
        void shouldPropagateAbsentProfileClaims(
            boolean bootstrapOperation
        ) {
            // Arrange
            Jwt jwt = Jwt.withTokenValue("test-access-token")
                .header("alg", "RS256")
                .issuer(ISSUER)
                .subject(SUBJECT)
                .claim("email_verified", true)
                .build();

            if (bootstrapOperation) {
                when(service.bootstrap(
                    any(AuthenticatedIdentity.class)
                )).thenThrow(new ServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "El perfil de identidad está incompleto"
                ));
            } else {
                when(service.getCurrentUser(
                    any(AuthenticatedIdentity.class)
                )).thenReturn(applicationResponse());
            }

            // Act
            invoke(bootstrapOperation, jwt);

            // Assert
            verifyServiceInvocation(
                bootstrapOperation,
                new AuthenticatedIdentity(
                    ISSUER,
                    SUBJECT,
                    null,
                    null,
                    null,
                    true
                )
            );

            if (bootstrapOperation) {
                captureError(Status.Code.INVALID_ARGUMENT);
            } else {
                captureSuccessfulResponse();
            }
        }
    }

    @Nested
    @DisplayName("Unauthenticated requests")
    class AuthenticationTests {

        @Test
        @DisplayName("Should reject bootstrap without JWT context")
        void shouldRejectUnauthenticatedBootstrap() {
            // Act
            GrpcTestContext.runWithoutJwt(
                () -> grpcService.bootstrapUser(
                    BootstrapUserRequest.getDefaultInstance(),
                    observer
                )
            );

            // Assert
            var error =
                captureError(Status.Code.UNAUTHENTICATED);

            assertThat(error.getStatus().getDescription())
                .isEqualTo("Se requiere autenticación");

            verifyNoInteractions(service);
        }

        @Test
        @DisplayName("Should reject current user lookup without JWT context")
        void shouldRejectUnauthenticatedCurrentUser() {
            // Act
            GrpcTestContext.runWithoutJwt(
                () -> grpcService.getCurrentUser(
                    GetCurrentUserRequest.getDefaultInstance(),
                    observer
                )
            );

            // Assert
            var error =
                captureError(Status.Code.UNAUTHENTICATED);

            assertThat(error.getStatus().getDescription())
                .isEqualTo("Se requiere autenticación");

            verifyNoInteractions(service);
        }
    }

    @Nested
    @DisplayName("Classified service errors")
    class ServiceErrorTests {

        @ParameterizedTest
        @EnumSource(ErrorCode.class)
        @DisplayName("Should translate bootstrap service errors")
        void shouldTranslateBootstrapErrors(
            ErrorCode errorCode
        ) {
            // Arrange
            String message = "Classified service error";

            when(service.bootstrap(validIdentity()))
                .thenThrow(
                    new ServiceException(errorCode, message)
                );

            // Act
            bootstrap(validJwt());

            // Assert
            var exception = captureError(
                Status.Code.valueOf(errorCode.name())
            );

            assertThat(exception.getStatus().getDescription())
                .isEqualTo(
                    errorCode == ErrorCode.INTERNAL
                        ? "Error interno del servidor"
                        : message
                );

            verifyServiceInvocation(
                true,
                validIdentity()
            );
        }

        @ParameterizedTest
        @EnumSource(ErrorCode.class)
        @DisplayName("Should translate current user service errors")
        void shouldTranslateCurrentUserErrors(
            ErrorCode errorCode
        ) {
            // Arrange
            String message = "Classified service error";

            when(service.getCurrentUser(validIdentity()))
                .thenThrow(
                    new ServiceException(errorCode, message)
                );

            // Act
            getCurrentUser(validJwt());

            // Assert
            var exception = captureError(
                Status.Code.valueOf(errorCode.name())
            );

            assertThat(exception.getStatus().getDescription())
                .isEqualTo(
                    errorCode == ErrorCode.INTERNAL
                        ? "Error interno del servidor"
                        : message
                );

            verifyServiceInvocation(
                false,
                validIdentity()
            );
        }
    }

    @Nested
    @DisplayName("Unexpected failures")
    class UnexpectedFailureTests {

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should sanitize unexpected internal errors")
        void shouldSanitizeUnexpectedErrors(
            boolean bootstrapOperation
        ) {
            // Arrange
            var failure = new IllegalStateException(
                "Sensitive internal database information"
            );

            stubFailure(
                bootstrapOperation,
                failure
            );

            // Act
            invoke(bootstrapOperation, validJwt());

            // Assert
            var exception =
                captureError(Status.Code.INTERNAL);

            assertThat(exception.getStatus().getDescription())
                .isEqualTo("Error interno del servidor")
                .doesNotContain("Sensitive");

            verifyServiceInvocation(
                bootstrapOperation,
                validIdentity()
            );
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should translate illegal arguments")
        void shouldTranslateIllegalArguments(
            boolean bootstrapOperation
        ) {
            // Arrange
            stubFailure(
                bootstrapOperation,
                new IllegalArgumentException(
                    "Invalid argument"
                )
            );

            // Act
            invoke(bootstrapOperation, validJwt());

            // Assert
            var exception =
                captureError(Status.Code.INVALID_ARGUMENT);

            assertThat(exception.getStatus().getDescription())
                .isEqualTo("Invalid argument");

            verifyServiceInvocation(
                bootstrapOperation,
                validIdentity()
            );
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should preserve existing gRPC status exceptions")
        void shouldPreserveGrpcStatus(
            boolean bootstrapOperation
        ) {
            // Arrange
            StatusRuntimeException failure =
                Status.UNAVAILABLE
                    .withDescription("Service unavailable")
                    .asRuntimeException();

            stubFailure(
                bootstrapOperation,
                failure
            );

            // Act
            invoke(bootstrapOperation, validJwt());

            // Assert
            var exception =
                captureError(Status.Code.UNAVAILABLE);

            assertThat(exception).isSameAs(failure);

            verifyServiceInvocation(
                bootstrapOperation,
                validIdentity()
            );
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Should handle unexpected null application responses")
        void shouldHandleNullApplicationResponse(
            boolean bootstrapOperation
        ) {
            // Arrange
            if (bootstrapOperation) {
                when(service.bootstrap(validIdentity()))
                    .thenReturn(null);
            } else {
                when(service.getCurrentUser(validIdentity()))
                    .thenReturn(null);
            }

            // Act
            invoke(bootstrapOperation, validJwt());

            // Assert
            var exception =
                captureError(Status.Code.INTERNAL);

            assertThat(exception.getStatus().getDescription())
                .isEqualTo("Error interno del servidor");

            verifyServiceInvocation(
                bootstrapOperation,
                validIdentity()
            );
        }
    }
}
