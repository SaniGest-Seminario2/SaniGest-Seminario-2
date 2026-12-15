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
 * Reglas de un token <b>de servicio</b> (client credentials), además de firma, emisor y vigencia: {@code typ=Bearer},
 * {@code aud} contiene la audiencia de este servicio y {@code azp} identifica al cliente confidencial.
 * <p>
 * Un access token de usuario lleva {@code aud=sanigest-api} y no la audiencia interna del servicio, de modo que no
 * sirve como credencial de servicio; y un token de servicio no lleva {@code sanigest-api}, de modo que
 * {@link AccessTokenValidator} lo rechaza como token de usuario.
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
