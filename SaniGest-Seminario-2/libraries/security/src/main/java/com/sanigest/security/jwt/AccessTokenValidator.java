package com.sanigest.security.jwt;

import java.util.List;
import java.util.Objects;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Reglas propias de SaniGest que un JWT debe cumplir para usarse como <b>access token de usuario</b>, además de
 * firma, issuer y vigencia (que valida {@code NimbusJwtDecoder} con {@code JwtValidators}).
 * <ul>
 *   <li><b>Audiencia</b>: {@code aud} debe contener la audiencia pública ({@code sanigest-api}). Keycloak la añade
 *       con el client scope {@code sanigest-api-audience}. {@code azp} (el cliente que pidió el token) <b>no</b> la
 *       sustituye: un token emitido para {@code account} con {@code azp=sanigest-postman} se rechaza.</li>
 *   <li><b>Tipo</b>: claim {@code typ} igual a {@code Bearer}. Keycloak marca los ID tokens con {@code ID} y los
 *       refresh tokens con {@code Refresh} (además firmados con HMAC, que el decoder ya rechaza por algoritmo).</li>
 *   <li><b>Sujeto</b>: {@code sub} presente; es la mitad de la identidad externa {@code (iss, sub)}.</li>
 * </ul>
 * Los tokens de servicio (client credentials) no reciben {@code sanigest-api} como audiencia, de modo que no
 * pueden usarse como tokens de usuario en las rutas públicas.
 * <p>
 * Los mensajes de error no incluyen valores de claims: solo describen la regla incumplida.
 */
public final class AccessTokenValidator implements OAuth2TokenValidator<Jwt> {

    /** Valor de {@code typ} que Keycloak asigna a los access tokens. */
    public static final String ACCESS_TOKEN_TYPE = "Bearer";

    private final String audience;

    public AccessTokenValidator(String audience) {
        Objects.requireNonNull(audience, "audience");
        if (audience.isBlank()) {
            throw new IllegalArgumentException("audience no puede estar vacía");
        }
        this.audience = audience;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            return failure("El token no contiene el sujeto (sub)");
        }
        if (!ACCESS_TOKEN_TYPE.equals(jwt.getClaimAsString("typ"))) {
            return failure("El token no es un access token");
        }
        List<String> audiences = jwt.getAudience();
        if (audiences == null || !audiences.contains(audience)) {
            return failure("El token no está destinado a esta API");
        }
        return OAuth2TokenValidatorResult.success();
    }

    public String audience() {
        return audience;
    }

    private static OAuth2TokenValidatorResult failure(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
