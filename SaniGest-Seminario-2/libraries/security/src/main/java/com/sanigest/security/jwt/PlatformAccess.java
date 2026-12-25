package com.sanigest.security.jwt;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Acceso al panel de plataforma, solo para los dueños de SaniGest (docs/platform-panel.md). Se decide con dos claims del
 * access token ya validado:
 * <ul>
 *   <li>{@code realm_access.roles} contiene {@code PLATFORM_ADMIN}: se asigna a mano en Keycloak; ninguna empresa ni
 *       invitación lo concede.</li>
 *   <li>{@code amr} contiene {@code otp}: esta sesión pasó por el código de verificación. Tener la verificación en dos
 *       pasos configurada no basta.</li>
 * </ul>
 */
public final class PlatformAccess {

    public static final String DENIED = "Acceso denegado";
    public static final String SECOND_FACTOR_REQUIRED =
        "Para usar el panel de plataforma, inicie sesión con la verificación en dos pasos";

    private static final String ROLE = "PLATFORM_ADMIN";
    private static final String SECOND_FACTOR = "otp";

    private PlatformAccess() {}

    /** Motivo por el que se niega el acceso; vacío si se concede. Un claim ausente o con otra forma lo niega. */
    public static Optional<String> denial(Jwt jwt) {
        if (!isPlatformAccount(jwt)) {
            return Optional.of(DENIED);
        }
        return contains(jwt.getClaim("amr"), SECOND_FACTOR) ? Optional.empty() : Optional.of(SECOND_FACTOR_REQUIRED);
    }

    /** La cuenta es de SaniGest, aunque esta sesión no pueda abrir el panel. Esas cuentas no registran empresas. */
    public static boolean isPlatformAccount(Jwt jwt) {
        return jwt.getClaim("realm_access") instanceof Map<?, ?> access && contains(access.get("roles"), ROLE);
    }

    private static boolean contains(Object claim, String value) {
        return claim instanceof Collection<?> values && values.contains(value);
    }
}
