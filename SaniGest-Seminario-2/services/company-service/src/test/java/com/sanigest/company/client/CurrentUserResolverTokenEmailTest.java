package com.sanigest.company.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;

import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** {@link CurrentUserResolver#resolveWithTokenEmail()}: the validated JWT's email must match the profile's. */
class CurrentUserResolverTokenEmailTest {

    private static final UUID INTERNAL_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final UserServiceClient client = mock(UserServiceClient.class);

    @Test
    void acceptsMatchingVerifiedEmailIgnoringCase() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("accountant@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "Accountant@Example.com")
            .claim("email_verified", true));

        var identity = resolver.resolveWithTokenEmail();

        assertEquals(INTERNAL_ID, identity.userId());
        assertEquals("accountant@example.com", identity.email());
        verify(client, times(1)).getCurrentUser("Bearer t");
    }

    @Test
    void rejectsWhenTheProfileProjectionIsStale() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("old@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "new@example.com").claim("email_verified", true));

        var exception = assertThrows(ServiceException.class, resolver::resolveWithTokenEmail);

        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        assertFalse(exception.getMessage().contains("@"), "It does not reveal emails");
    }

    @Test
    void rejectsAnOldJwtAfterTheEmailChangeWasSynchronized() {
        // User Service already applied the new email; the earlier JWT keeps the old one.
        when(client.getCurrentUser("Bearer t")).thenReturn(user("new@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "old@example.com").claim("email_verified", true));

        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, resolver::resolveWithTokenEmail).getCode());
    }

    @Test
    void acceptsTheNewJwtAfterTheEmailChangeWasSynchronized() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("new@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "new@example.com").claim("email_verified", true));

        var identity = resolver.resolveWithTokenEmail();

        assertEquals(INTERNAL_ID, identity.userId(), "The internal UUID does not change with the email");
        assertEquals("new@example.com", identity.email());
    }

    @Test
    void rejectsTokenWithoutEmailClaim() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("accountant@example.com"));
        var resolver = resolver(builder -> builder.claim("email_verified", true));

        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, resolver::resolveWithTokenEmail).getCode());
    }

    @Test
    void rejectsTokenWhoseEmailIsNotVerified() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("accountant@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "accountant@example.com")
            .claim("email_verified", false));

        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, resolver::resolveWithTokenEmail).getCode());
    }

    @Test
    void plainResolveIsUnchanged() {
        when(client.getCurrentUser("Bearer t")).thenReturn(user("old@example.com"));
        var resolver = resolver(builder -> builder.claim("email", "new@example.com"));

        assertEquals("old@example.com", resolver.resolve().email(), "CreateCompany and CreateInvitation do not change");
    }

    private CurrentUserResolver resolver(UnaryOperator<Jwt.Builder> claims) {
        return new CurrentUserResolver(client, () -> claims.apply(Jwt.withTokenValue("t").header("alg", "none")
            .issuer("http://localhost:8080/realms/sanigest").subject("kc-subject")
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))).build());
    }

    private static UserResponse user(String email) {
        return UserResponse.newBuilder().setId(INTERNAL_ID.toString()).setEmail(email).setEmailVerified(true)
            .setStatus(UserStatus.ACTIVE).build();
    }
}
