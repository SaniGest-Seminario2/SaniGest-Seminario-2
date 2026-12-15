package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;

import java.time.Instant;
import java.util.UUID;

/** Invitación pendiente vista por su destinatario: sin token, hash, correo ni datos del invitador. */
public record MyInvitationView(UUID invitationId, Long companyId, String companyName, CompanyRole role,
                               Instant createdAt, Instant expiresAt) {
}
