package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Invitación con su ciclo de vida, para administradores con permiso de lectura. {@code status} es el estado efectivo
 * (una PENDING vencida se informa como EXPIRED). Nunca incluye el token ni su hash.
 */
public record InvitationDetailBody(String id, long companyId, String email, String role, String status,
                                   String invitedBy, Instant createdAt, Instant expiresAt, Instant updatedAt,
                                   int resendCount, Instant lastSentAt, Instant acceptedAt, String acceptedBy,
                                   Instant revokedAt, String revokedBy, Instant declinedAt, String declinedBy) {

    /** Sin el correo del invitado. */
    @Override
    public String toString() {
        return "InvitationDetailBody[id=" + id + ", companyId=" + companyId + ", role=" + role + ", status=" + status + "]";
    }
}
