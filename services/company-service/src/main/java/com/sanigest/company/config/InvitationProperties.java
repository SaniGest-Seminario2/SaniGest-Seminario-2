package com.sanigest.company.config;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración de invitaciones empresariales ({@code company.invitation.*}).
 *
 * @param ttl vigencia de una invitación nueva. Por defecto 48 h. Debe estar entre {@link #MIN_TTL} y
 *            {@link #MAX_TTL}: el mínimo detecta valores sin unidad (Spring interpreta "48" como 48 ms) y
 *            el máximo evita invitaciones prácticamente permanentes por error.
 */
@ConfigurationProperties("company.invitation")
public record InvitationProperties(@DefaultValue("48h") Duration ttl) {

    public static final Duration DEFAULT_TTL = Duration.ofHours(48);
    public static final Duration MIN_TTL = Duration.ofMinutes(1);
    public static final Duration MAX_TTL = Duration.ofDays(7);

    public InvitationProperties {
        if (ttl == null) {
            ttl = DEFAULT_TTL;
        }
        if (ttl.compareTo(MIN_TTL) < 0 || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException(
                "company.invitation.ttl debe estar entre " + MIN_TTL + " y " + MAX_TTL + ": " + ttl);
        }
    }

    /** Fecha de expiración de una invitación creada en {@code createdAt}. */
    public Instant expirationFrom(Instant createdAt) {
        return Objects.requireNonNull(createdAt, "createdAt").plus(ttl);
    }
}
