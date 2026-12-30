package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Result of declining an invitation: metadata only (without token or email). */
public record DeclinedInvitationBody(String invitationId, long companyId, String status, Instant declinedAt) {
}
