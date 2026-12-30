package com.sanigest.security.service;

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
            return failure("El token de servicio no es un access token");
        }
        List<String> audiences = jwt.getAudience();
        if (audiences == null || !audiences.contains(audience)) {
            return failure("El token de servicio no está destinado a este servicio");
        }
        String azp = jwt.getClaimAsString("azp");
        if (azp == null || azp.isBlank()) {
            return failure("El token de servicio no identifica al cliente (azp)");
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
