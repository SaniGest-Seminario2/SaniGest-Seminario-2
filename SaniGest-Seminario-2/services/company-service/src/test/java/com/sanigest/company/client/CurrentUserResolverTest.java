package com.sanigest.company.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.Status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;

class CurrentUserResolverTest {

    private static final String KEYCLOAK_SUBJECT = "4f1c0b1e-0000-4000-8000-00000000abcd";
    private static final UUID INTERNAL_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final UserServiceClient client = mock(UserServiceClient.class);
    private final CurrentUserResolver resolver = new CurrentUserResolver(client, () -> jwt("access-token"));

    @Test
    void resolvesInternalIdentityAndPropagatesOriginalJwt() {
        when(client.getCurrentUser("Bearer access-token")).thenReturn(activeUser().build());

        var identity = resolver.resolve();

        assertEquals(INTERNAL_ID, identity.userId());
        assertNotEquals(KEYCLOAK_SUBJECT, identity.userId().toString());
        assertEquals("carlos@example.com", identity.email());
        assertTrue(identity.emailVerified());
        verify(client).getCurrentUser("Bearer access-token");
    }

    @Test
    void rejectsMissingAuthenticatedIdentity() {
        var withoutContext = new CurrentUserResolver(client,
            () -> { throw Status.UNAUTHENTICATED.asRuntimeException(); });

        assertCode(ErrorCode.UNAUTHENTICATED, withoutContext::resolve);
        assertCode(ErrorCode.UNAUTHENTICATED, new CurrentUserResolver(client, () -> null)::resolve);
        verifyNoInteractions(client);
    }

    @Test
    void defaultConstructorReadsGrpcSecurityContext() {
        // Outside an authenticated gRPC call there is no JWT in the context.
        assertCode(ErrorCode.UNAUTHENTICATED, new CurrentUserResolver(client)::resolve);
        verifyNoInteractions(client);
    }

    @Test
    void rejectsUnverifiedEmail() {
        when(client.getCurrentUser(anyString())).thenReturn(activeUser().setEmailVerified(false).build());
        assertCode(ErrorCode.PERMISSION_DENIED, resolver::resolve);
    }

    @ParameterizedTest
    @EnumSource(value = UserStatus.class, names = {"SUSPENDED", "DEACTIVATED", "PENDING_VERIFICATION"})
    void rejectsInactiveUsers(UserStatus status) {
        when(client.getCurrentUser(anyString())).thenReturn(activeUser().setStatus(status).build());
        assertCode(ErrorCode.PERMISSION_DENIED, resolver::resolve);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-a-uuid", "1-2-3-4-5", "550e8400e29b41d4a716446655440000"})
    void rejectsInvalidInternalId(String id) {
        when(client.getCurrentUser(anyString())).thenReturn(activeUser().setId(id).build());
        assertCode(ErrorCode.INTERNAL, resolver::resolve);
    }

    @Test
    void rejectsEmptyOrIncompleteResponses() {
        when(client.getCurrentUser(anyString())).thenReturn(UserResponse.getDefaultInstance());
        assertCode(ErrorCode.INTERNAL, resolver::resolve);

        when(client.getCurrentUser(anyString())).thenReturn(activeUser().setEmail("").build());
        assertCode(ErrorCode.INTERNAL, resolver::resolve);

        when(client.getCurrentUser(anyString()))
            .thenReturn(activeUser().setStatus(UserStatus.USER_STATUS_UNSPECIFIED).build());
        assertCode(ErrorCode.INTERNAL, resolver::resolve);
    }

    @Test
    void preservesRemoteErrorCodes() {
        assertRemoteError(Status.UNAUTHENTICATED, ErrorCode.UNAUTHENTICATED);
        assertRemoteError(Status.NOT_FOUND.withDescription("Usuario no encontrado"), ErrorCode.NOT_FOUND);
        assertRemoteError(Status.PERMISSION_DENIED.withDescription("La cuenta no se encuentra activa"),
            ErrorCode.PERMISSION_DENIED);
        assertRemoteError(Status.UNAVAILABLE, ErrorCode.UNAVAILABLE);
        assertRemoteError(Status.DEADLINE_EXCEEDED, ErrorCode.DEADLINE_EXCEEDED);
        assertRemoteError(Status.INTERNAL, ErrorCode.INTERNAL);
        assertRemoteError(Status.CANCELLED, ErrorCode.INTERNAL);
    }

    @Test
    void keepsSafeUserServiceMessagesAndHidesInfrastructureDetails() {
        when(client.getCurrentUser(anyString())).thenThrow(
            Status.PERMISSION_DENIED.withDescription("Debes verificar tu correo electrónico").asRuntimeException());
        assertEquals("Debes verificar tu correo electrónico",
            assertThrows(ServiceException.class, resolver::resolve).getMessage());

        doThrow(Status.UNAVAILABLE.withDescription("io exception: user-service/172.18.0.5:50052").asRuntimeException())
            .when(client).getCurrentUser(anyString());
        var message = assertThrows(ServiceException.class, resolver::resolve).getMessage();
        assertFalse(message.contains("172.18"));
        assertFalse(message.contains("50052"));
    }

    private void assertRemoteError(Status remote, ErrorCode expected) {
        reset(client);
        when(client.getCurrentUser(anyString())).thenThrow(remote.asRuntimeException());
        assertCode(expected, resolver::resolve);
    }

    private static void assertCode(ErrorCode expected, org.junit.jupiter.api.function.Executable call) {
        assertEquals(expected, assertThrows(ServiceException.class, call).getCode());
    }

    private static UserResponse.Builder activeUser() {
        return UserResponse.newBuilder()
            .setId(INTERNAL_ID.toString())
            .setFirstName("Carlos")
            .setLastName("Núñez")
            .setEmail("carlos@example.com")
            .setEmailVerified(true)
            .setStatus(UserStatus.ACTIVE);
    }

    private static Jwt jwt(String token) {
        return Jwt.withTokenValue(token)
            .header("alg", "none")
            .issuer("http://localhost:8080/realms/sanigest")
            .subject(KEYCLOAK_SUBJECT)
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    }
}
