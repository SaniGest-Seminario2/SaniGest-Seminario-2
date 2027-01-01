package com.sanigest.gateway.dtos.invitation;

import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

/** Result of declining an invitation: metadata only (without token or email). */
public record DeclinedInvitationBody(
    String invitationId,
    long companyId,
    @AllowedValues(of = InvitationStatus.class) String status,
    Instant declinedAt
) {
}
