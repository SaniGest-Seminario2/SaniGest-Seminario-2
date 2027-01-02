package com.sanigest.company.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.company.support.InMemoryCacheService;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.enums.ErrorCode;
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
    private static final Duration TTL = Duration.ofSeconds(45);

    private final UserServiceClient client = mock(UserServiceClient.class);
    private final InMemoryCacheService cache = new InMemoryCacheService();

    @Test
    void secondResolutionOfTheSameSubjectDoesNotCallUserService() {
        when(client.getCurrentUser("Bearer t1")).thenReturn(user(UserStatus.ACTIVE));

        var first = resolver("t1", SUBJECT).resolve();
        var second = resolver("t2", SUBJECT).resolve();

        assertEquals(first, second);
        verify(client, times(1)).getCurrentUser(anyString());
        var key = cache.values.keySet().iterator().next();
        assertFalse(key.contains(SUBJECT), "the key does not expose the sub");
        assertEquals(TTL, cache.ttls.get(key));
    }

    @Test
    void sujetosDistintosNoCompartenEntrada() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE));

        resolver("t1", SUBJECT).resolve();
        resolver("t2", "otro-sujeto").resolve();

        verify(client, times(2)).getCurrentUser(anyString());
        assertEquals(2, cache.values.size());
    }

    @Test
    void errorsAreNotCached() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.SUSPENDED));

        var resolver = resolver("t1", SUBJECT);
        assertThrows(ServiceException.class, resolver::resolve);
        var exception = assertThrows(ServiceException.class, resolver::resolve);

        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        assertTrue(cache.values.isEmpty());
        verify(client, times(2)).getCurrentUser(anyString());
    }

    @Test
    void resolveWithTokenEmailAlwaysQueriesTheCurrentProfile() {
        when(client.getCurrentUser(anyString())).thenReturn(user(UserStatus.ACTIVE));
        var resolver = resolver("t1", SUBJECT);
        resolver.resolve();

        resolver.resolveWithTokenEmail();

        verify(client, times(2)).getCurrentUser(anyString());
    }

    private CurrentUserResolver resolver(String token, String subject) {
        Jwt jwt = Jwt.withTokenValue(token).header("alg", "none")
            .issuer("http://localhost:8080/realms/sanigest").subject(subject)
            .claim("email", "carlos@example.com").claim("email_verified", true)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return new CurrentUserResolver(client, () -> jwt, cache, TTL);
    }

    private static UserResponse user(UserStatus status) {
        return UserResponse.newBuilder().setId(INTERNAL_ID.toString()).setEmail("carlos@example.com")
            .setEmailVerified(true).setStatus(status).build();
    }
}
