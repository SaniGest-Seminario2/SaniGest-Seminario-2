package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.status.InvitationStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Result of declining an invitation: metadata only, without token, hash or email.
 *
 * @param replayed {@code true} if this same recipient had already declined it and there were no new
 * effects
 */
public record DeclinedInvitation(UUID invitationId, Long companyId, InvitationStatus status, Instant declinedAt,
                                 boolean replayed) {
    public DeclinedInvitation {
        Objects.requireNonNull(invitationId, "invitationId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(declinedAt, "declinedAt");
    }
}
