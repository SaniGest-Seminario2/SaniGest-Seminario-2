package com.sanigest.gateway.dtos;

import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;

/** Result of declining an invitation: metadata only (without token or email). */
public record DeclinedInvitationBody(
    String invitationId,
    long companyId,
    @Values(of = InvitationStatus.class) String status,
    Instant declinedAt
) {
}
