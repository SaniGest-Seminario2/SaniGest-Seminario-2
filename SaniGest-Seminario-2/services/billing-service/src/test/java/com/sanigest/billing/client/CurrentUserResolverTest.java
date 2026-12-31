package com.sanigest.billing.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.grpc.user.UserServiceClient;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class CurrentUserResolverTest {

    @Test
    void theAuthorIsTheNameOrTheEmailOfWhoHasNone() {
        var user = UserResponse.newBuilder().setId(UUID.randomUUID().toString()).setEmail("carlos@example.com")
            .setEmailVerified(true).setStatus(UserStatus.ACTIVE).build();
        var client = mock(UserServiceClient.class);
        when(client.getCurrentUser(anyString())).thenReturn(user,
            user.toBuilder().setFirstName(" Ana ").setLastName("Prueba").build(),
            user.toBuilder().setEmail("a".repeat(254)).build());
        var resolver = new CurrentUserResolver(client);

        assertEquals("carlos@example.com", resolver.resolve("Bearer t").displayName());
        assertEquals("Ana Prueba", resolver.resolve("Bearer t").displayName());
        assertEquals(200, resolver.resolve("Bearer t").displayName().length());
    }
}
