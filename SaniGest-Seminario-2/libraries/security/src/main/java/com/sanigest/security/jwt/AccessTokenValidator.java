package com.sanigest.security.jwt;

import java.util.List;
import java.util.Objects;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * SaniGest's own rules that a JWT must meet to be used as a <b>user access token</b>, in addition to signature,
 * issuer and validity (which {@code NimbusJwtDecoder} validates with {@code JwtValidators}).
 * <ul>
 *   <li><b>Audience</b>: {@code aud} must contain the public audience ({@code sanigest-api}). Keycloak adds it
 *       with the {@code sanigest-api-audience} client scope. {@code azp} (the client that requested the token) does
 *       <b>not</b>
 *       replace it: a token issued for {@code account} with {@code azp=sanigest-postman} is rejected.</li>
 *   <li><b>Type</b>: {@code typ} claim equal to {@code Bearer}. Keycloak marks ID tokens with {@code ID} and
 *       refresh tokens with {@code Refresh} (also signed with HMAC, which the decoder already rejects by
 *       algorithm).</li>
 *   <li><b>Subject</b>: {@code sub} present; it is half of the external identity {@code (iss, sub)}.</li>
 * </ul>
 * Service tokens (client credentials) do not get {@code sanigest-api} as an audience, so they cannot be used as user
 * tokens on the public routes.
 * <p>
 * Error messages do not include claim values: they only describe the rule that was not met.
 */
public final class AccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    /** Value of {@code typ} that Keycloak assigns to access tokens. */
    public static final String ACCESS_TOKEN_TYPE = "Bearer";

    private final String audience;

    public AccessTokenValidator(String audience) {
        Objects.requireNonNull(audience, "audience");
        if (audience.isBlank()) {
            throw new IllegalArgumentException("audience cannot be empty");
        }
        this.audience = audience;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            return rejection("The token does not contain the subject (sub)");
        }
        if (!ACCESS_TOKEN_TYPE.equals(jwt.getClaimAsString("typ"))) {
            return rejection("The token is not an access token");
        }
        List<String> audiences = jwt.getAudience();
        if (audiences == null || !audiences.contains(audience)) {
            return rejection("The token is not intended for this API");
        }
        return OAuth2TokenValidatorResult.success();
    }

    public String audience() {
        return audience;
    }

    private static OAuth2TokenValidatorResult rejection(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
