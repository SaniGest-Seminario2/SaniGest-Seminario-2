package com.sanigest.authorization.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.InMemoryCacheService;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CurrentUserResolverCacheTest {

    private static final String SUBJECT = "4f1c0b1e-0000-4000-8000-00000000abcd";
    private static final UUID INTERNAL_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final UserServiceClient client = mock(UserServiceClient.class);
    private final InMemoryCacheService cache = new InMemoryCacheService();

    @Test
    void segundaResolucionUsaLaCache() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE));

        var first = resolver(jwt("t1")).resolve("Bearer t1");
        var second = resolver(jwt("t2")).resolve("Bearer t2");

        assertEquals(INTERNAL_ID, first.userId());
        assertEquals(first, second);
        verify(client, times(1)).getCurrentUser(anyString());
    }

    @Test
    void noCacheIfTheHeaderIsNotTheContextJwt() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE));

        resolver(jwt("t1")).resolve("Bearer otro");

        assertTrue(cache.values.isEmpty());
    }

    @Test
    void withoutGrpcContextNothingIsCachedAndItKeepsWorking() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE));
        var resolver = new CurrentUserResolver(client, () -> {
            throw new IllegalStateException("no context");
        }, cache, Duration.ofMinutes(1));

        assertEquals(INTERNAL_ID, resolver.resolve("Bearer t1").userId());
        assertTrue(cache.values.isEmpty());
    }

    @Test
    void errorsAreNotCached() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.SUSPENDED));

        assertThrows(ServiceException.class, () -> resolver(jwt("t1")).resolve("Bearer t1"));

        assertTrue(cache.values.isEmpty());
    }

    @Test
    void theAuthorIsTheNameOrTheEmailOfWhoHasNone() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE),
            user(UserStatus.ACTIVE).toBuilder().setFirstName(" Ana ").setLastName("Prueba").build(),
            user(UserStatus.ACTIVE).toBuilder().setEmail("a".repeat(254)).build());
        var resolver = new CurrentUserResolver(client);

        assertEquals("carlos@example.com", resolver.resolve("Bearer t1").displayName());
        assertEquals("Ana Prueba", resolver.resolve("Bearer t1").displayName());
        assertEquals(200, resolver.resolve("Bearer t1").displayName().length());
    }

    private CurrentUserResolver resolver(Jwt jwt) {
        return new CurrentUserResolver(client, () -> jwt, cache, Duration.ofMinutes(1));
    }

    private static Jwt jwt(String token) {
        return Jwt.withTokenValue(token).header("alg", "none").issuer("http://localhost:8080/realms/sanigest")
            .subject(SUBJECT).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    private static UserResponse user(UserStatus status) {
        return UserResponse.newBuilder().setId(INTERNAL_ID.toString()).setEmail("carlos@example.com")
            .setEmailVerified(true).setStatus(status).build();
    }
}
