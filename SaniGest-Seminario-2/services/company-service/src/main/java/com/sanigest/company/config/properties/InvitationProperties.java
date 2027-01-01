package com.sanigest.company.config.properties;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of company invitations ({@code company.invitation.*}).
 *
 * @param ttl            validity of a new invitation (and of each resend). 48 h by default. It must be between
 *                       {@link #MIN_TTL} and {@link #MAX_TTL}: the minimum detects values without a unit (Spring
 *                       interprets
 *                       "48" as 48 ms) and the maximum avoids practically permanent invitations by mistake.
 * @param resendCooldown minimum wait between two sends of the same invitation (creation or resend). It limits abuse
 * of the recipient's mailbox and absorbs double clicks; a retry within the wait gets
 *                       {@code RESOURCE_EXHAUSTED} with no effects.
 * @param maxResends resends allowed per invitation. Past the maximum it has to be revoked and another one created.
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
                "company.invitation.ttl must be between " + MIN_TTL + " and " + MAX_TTL + ": " + ttl);
        }
        if (resendCooldown == null) {
            resendCooldown = DEFAULT_RESEND_COOLDOWN;
        }
        if (resendCooldown.isNegative() || resendCooldown.compareTo(ttl) > 0) {
            throw new IllegalArgumentException("company.invitation.resend-cooldown must be >= 0 and not greater than ttl");
        }
        if (maxResends < 0 || maxResends > 20) {
            throw new IllegalArgumentException("company.invitation.max-resends must be between 0 and 20");
        }
        this.ttl = ttl;
        this.resendCooldown = resendCooldown;
        this.maxResends = maxResends;
    }

    /** Validity only; resends with the default values. */
    public InvitationProperties(Duration ttl) {
        this(ttl, DEFAULT_RESEND_COOLDOWN, DEFAULT_MAX_RESENDS);
    }

    /** Expiry date of an invitation created (or resent) at {@code createdAt}. */
    public Instant expirationFrom(Instant createdAt) {
        return Objects.requireNonNull(createdAt, "createdAt").plus(ttl);
    }
}
