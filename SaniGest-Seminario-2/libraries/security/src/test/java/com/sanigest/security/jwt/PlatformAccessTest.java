package com.sanigest.security.jwt;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class PlatformAccessTest {

    private static final Map<String, Object> ADMIN = Map.of("roles", List.of("USER", "PLATFORM_ADMIN"));

    @Test
    void requiresTheRoleAndTheSecondFactorOfThisSession() {
        assertEquals(Optional.empty(), denial(Map.of("realm_access", ADMIN, "amr", List.of("pwd", "otp"))));
        assertEquals(Optional.of(PlatformAccess.SECOND_FACTOR_REQUIRED), denial(Map.of("realm_access", ADMIN)));
        assertEquals(Optional.of(PlatformAccess.SECOND_FACTOR_REQUIRED),
            denial(Map.of("realm_access", ADMIN, "amr", List.of("pwd"))));
    }

    @Test
    void aUserWithoutTheRoleLearnsNothingEvenWithTheSecondFactor() {
        assertEquals(Optional.of(PlatformAccess.DENIED), denial(Map.of("amr", List.of("otp"))));
        assertEquals(Optional.of(PlatformAccess.DENIED),
            denial(Map.of("realm_access", Map.of("roles", List.of("USER")), "amr", List.of("otp"))));
    }

    @Test
    void aPlatformAccountIsRecognizedWithOrWithoutTheSecondFactor() {
        assertTrue(PlatformAccess.isPlatformAccount(jwt(Map.of("realm_access", ADMIN))));
        assertFalse(PlatformAccess.isPlatformAccount(jwt(Map.of("realm_access", Map.of("roles", List.of("USER"))))));
        assertFalse(PlatformAccess.isPlatformAccount(jwt(Map.of("roles", List.of("PLATFORM_ADMIN")))));
    }

    @Test
    void claimsWithAnotherShapeOrPlaceNeverGrant() {
        // A client role, a loose claim or a similar text are not the realm role.
        for (var claims : List.<Map<String, Object>>of(
                Map.of("resource_access", Map.of("sanigest-local", ADMIN), "amr", List.of("otp")),
                Map.of("roles", List.of("PLATFORM_ADMIN"), "amr", List.of("otp")),
                Map.of("realm_access", "PLATFORM_ADMIN", "amr", List.of("otp")),
                Map.of("realm_access", Map.of("roles", "PLATFORM_ADMIN"), "amr", List.of("otp")),
                Map.of("realm_access", Map.of("roles", List.of("platform_admin")), "amr", List.of("otp")),
                Map.of("realm_access", ADMIN, "amr", "otp"))) {
            assertTrue(denial(claims).isPresent(), claims.toString());
        }
    }

    private static Optional<String> denial(Map<String, Object> claims) {
        return PlatformAccess.findDenialReason(jwt(claims));
    }

    private static Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
            .claims(tokenClaims -> tokenClaims.putAll(claims)).build();
    }
}
