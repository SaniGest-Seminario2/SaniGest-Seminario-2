package com.sanigest.security.identity;

import com.sanigest.security.jwt.AccessTokenValidator;

import java.util.List;
import java.util.Objects;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Rules of a <b>service</b> token (client credentials), in addition to signature, issuer and validity:
 * {@code typ=Bearer}, {@code aud} contains this service's audience and {@code azp} identifies the confidential
 * client.
 * <p>
 * A user access token carries {@code aud=sanigest-api} and not the service's internal audience, so it does not work
 * as a service credential; and a service token does not carry {@code sanigest-api}, so {@link AccessTokenValidator}
 * rejects it as a user token.
 */
public final class ServiceTokenValidator implements OAuth2TokenValidator<Jwt> {

    private final String audience;

    public ServiceTokenValidator(String audience) {
        this.audience = Objects.requireNonNull(audience, "audience");
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (!AccessTokenValidator.ACCESS_TOKEN_TYPE.equals(jwt.getClaimAsString("typ"))) {
            return rejection("The service token is not an access token");
        }
        List<String> audiences = jwt.getAudience();
        if (audiences == null || !audiences.contains(audience)) {
            return rejection("The service token is not intended for this service");
        }
        String authorizedParty = jwt.getClaimAsString("azp");
        if (authorizedParty == null || authorizedParty.isBlank()) {
            return rejection("The service token does not identify the client (azp)");
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult rejection(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
