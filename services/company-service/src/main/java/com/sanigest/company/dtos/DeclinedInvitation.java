package com.sanigest.company.dtos;

import com.sanigest.company.enums.InvitationStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Resultado de rechazar una invitación: solo metadatos, sin token, hash ni correo.
 *
 * @param replayed {@code true} si ya estaba rechazada por este mismo destinatario y no hubo efectos nuevos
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
