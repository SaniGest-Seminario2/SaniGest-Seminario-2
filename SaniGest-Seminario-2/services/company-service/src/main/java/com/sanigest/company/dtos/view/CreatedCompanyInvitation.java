package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal result of creating an invitation: metadata only. It contains neither the token, nor its hash, nor
 * encrypted material; the secret only travels, encrypted, in the outbox event. It is not a REST or Protobuf
 * contract.
 */
public record CreatedCompanyInvitation(
    UUID invitationId,
    Long companyId,
    String email,
    CompanyRole role,
    InvitationStatus status,
    UUID invitedBy,
    Instant createdAt,
    Instant expiresAt
) {
    /** Without the recipient's email. */
    @Override
    public String toString() {
        return "CreatedCompanyInvitation[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
            + ", status=" + status + ", expiresAt=" + expiresAt + "]";
    }
}
