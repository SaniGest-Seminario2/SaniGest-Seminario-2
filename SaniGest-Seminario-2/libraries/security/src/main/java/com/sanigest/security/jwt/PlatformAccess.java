package com.sanigest.security.jwt;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Access to the platform panel, only for SaniGest's owners (docs/platform-panel.md). It is decided with two claims of
 * the already validated access token:
 * <ul>
 *   <li>{@code realm_access.roles} contains {@code PLATFORM_ADMIN}: assigned by hand in Keycloak; no company or
 *       invitation grants it.</li>
 *   <li>{@code amr} contains {@code otp}: this session went through the verification code. Having two-step
 *       verification set up is not enough.</li>
 * </ul>
 */
public final class PlatformAccess {

    public static final String DENIED = "Access denied";
    public static final String SECOND_FACTOR_REQUIRED =
        "The platform panel requires signing in with two-step verification";

    private static final String ROLE = "PLATFORM_ADMIN";
    private static final String SECOND_FACTOR = "otp";

    private PlatformAccess() {}

    /** Reason access is denied; empty if it is granted. A claim that is absent or has another shape denies it. */
    public static Optional<String> findDenialReason(Jwt jwt) {
        if (!isPlatformAccount(jwt)) {
            return Optional.of(DENIED);
        }
        return claimContains(jwt.getClaim("amr"), SECOND_FACTOR) ? Optional.empty()
            : Optional.of(SECOND_FACTOR_REQUIRED);
    }

    /** The account belongs to SaniGest, even if this session cannot open the panel. Those accounts do not register companies. */
    public static boolean isPlatformAccount(Jwt jwt) {
        return jwt.getClaim("realm_access") instanceof Map<?, ?> access && claimContains(access.get("roles"), ROLE);
    }

    private static boolean claimContains(Object claim, String value) {
        return claim instanceof Collection<?> values && values.contains(value);
    }
}
