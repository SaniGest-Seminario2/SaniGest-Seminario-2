package com.sanigest.security.jwt;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AccessTokenValidatorTest {

    private final AccessTokenValidator validator = new AccessTokenValidator("sanigest-api");

    @Test
    void acceptsKeycloakAccessTokenWithSaniGestAudience() {
        assertFalse(validator.validate(jwt(builder -> {})).hasErrors());
    }

    @Test
    void acceptsAudienceListContainingSaniGestApi() {
        assertFalse(validator.validate(jwt(builder -> builder.audience(List.of("account", "sanigest-api"))))
            .hasErrors());
    }

    @Test
    void rejectsTokenIssuedForAnotherAudienceEvenIfAzpIsSaniGestClient() {
        var result = validator.validate(jwt(builder -> builder.audience(List.of("account"))
            .claim("azp", "sanigest-postman")));
        assertTrue(result.hasErrors());
        assertEquals("invalid_token", result.getErrors().iterator().next().getErrorCode());
    }

    @Test
    void rejectsTokenWithoutAudience() {
        assertTrue(validator.validate(jwt(builder -> builder.claims(claims -> claims.remove("aud")))).hasErrors());
    }

    @Test
    void rejectsIdAndRefreshTokens() {
        assertTrue(validator.validate(jwt(builder -> builder.claim("typ", "ID"))).hasErrors());
        assertTrue(validator.validate(jwt(builder -> builder.claim("typ", "Refresh"))).hasErrors());
        assertTrue(validator.validate(jwt(builder -> builder.claims(claims -> claims.remove("typ")))).hasErrors());
    }

    @Test
    void rejectsMissingOrBlankSubject() {
        assertTrue(validator.validate(jwt(builder -> builder.claims(claims -> claims.remove("sub")))).hasErrors());
        assertTrue(validator.validate(jwt(builder -> builder.subject(" "))).hasErrors());
    }

    @Test
    void errorDescriptionsDoNotEchoClaimValues() {
        var result = validator.validate(jwt(builder -> builder.audience(List.of("audiencia-secreta-xyz"))));
        result.getErrors().forEach(error -> assertFalse(error.getDescription().contains("audiencia-secreta-xyz")));
    }

    @Test
    void audienceIsMandatory() {
        assertThrows(IllegalArgumentException.class, () -> new AccessTokenValidator(" "));
        assertThrows(NullPointerException.class, () -> new AccessTokenValidator(null));
        assertThrows(IllegalArgumentException.class, () -> new JwtSecurityProperties(""));
        assertEquals("sanigest-api", JwtSecurityProperties.DEFAULT_AUDIENCE);
    }

    private static Jwt jwt(Consumer<Jwt.Builder> custom) {
        var builder = Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .issuer("https://issuer.test/realms/sanigest")
            .subject("4f1c2b8e-0000-4000-8000-000000000001")
            .audience(List.of("sanigest-api"))
            .claim("typ", "Bearer")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(300));
        custom.accept(builder);
        return builder.build();
    }
}
