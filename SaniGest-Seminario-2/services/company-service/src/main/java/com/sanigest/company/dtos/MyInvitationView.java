package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;

import java.time.Instant;
import java.util.UUID;

/** Pending invitation as seen by its recipient: without token, hash, email or the inviter's data. */
public record MyInvitationView(UUID invitationId, Long companyId, String companyName, CompanyRole role,
                               Instant createdAt, Instant expiresAt) {
}
