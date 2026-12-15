package com.sanigest.company.config;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración de invitaciones empresariales ({@code company.invitation.*}).
 *
 * @param ttl            vigencia de una invitación nueva (y de cada reenvío). Por defecto 48 h. Debe estar entre
 *                       {@link #MIN_TTL} y {@link #MAX_TTL}: el mínimo detecta valores sin unidad (Spring interpreta
 *                       "48" como 48 ms) y el máximo evita invitaciones prácticamente permanentes por error.
 * @param resendCooldown espera mínima entre dos envíos de la misma invitación (creación o reenvío). Limita el abuso
 *                       del buzón del destinatario y absorbe dobles clics; un reintento dentro de la espera recibe
 *                       {@code RESOURCE_EXHAUSTED} sin efectos.
 * @param maxResends     reenvíos permitidos por invitación. Superado el máximo hay que revocarla y crear otra.
 */
@ConfigurationProperties("company.invitation")
public record InvitationProperties(
    Duration ttl,
    Duration resendCooldown,
    int maxResends
) {

    public static final Duration DEFAULT_TTL = Duration.ofHours(48);
    public static final Duration MIN_TTL = Duration.ofMinutes(1);
    public static final Duration MAX_TTL = Duration.ofDays(7);
    public static final Duration DEFAULT_RESEND_COOLDOWN = Duration.ofSeconds(60);
    public static final int DEFAULT_MAX_RESENDS = 5;

    @ConstructorBinding
    public InvitationProperties(
        @DefaultValue("48h") Duration ttl,
        @DefaultValue("60s") Duration resendCooldown,
        @DefaultValue("5") int maxResends
    ) {
        if (ttl == null) {
            ttl = DEFAULT_TTL;
        }
        if (ttl.compareTo(MIN_TTL) < 0 || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException(
                "company.invitation.ttl debe estar entre " + MIN_TTL + " y " + MAX_TTL + ": " + ttl);
        }
        if (resendCooldown == null) {
            resendCooldown = DEFAULT_RESEND_COOLDOWN;
        }
        if (resendCooldown.isNegative() || resendCooldown.compareTo(ttl) > 0) {
            throw new IllegalArgumentException("company.invitation.resend-cooldown debe ser >= 0 y no mayor que ttl");
        }
        if (maxResends < 0 || maxResends > 20) {
            throw new IllegalArgumentException("company.invitation.max-resends debe estar entre 0 y 20");
        }
        this.ttl = ttl;
        this.resendCooldown = resendCooldown;
        this.maxResends = maxResends;
    }

    /** Solo vigencia; reenvíos con los valores por defecto. */
    public InvitationProperties(Duration ttl) {
        this(ttl, DEFAULT_RESEND_COOLDOWN, DEFAULT_MAX_RESENDS);
    }

    /** Fecha de expiración de una invitación creada (o reenviada) en {@code createdAt}. */
    public Instant expirationFrom(Instant createdAt) {
        return Objects.requireNonNull(createdAt, "createdAt").plus(ttl);
    }
}
