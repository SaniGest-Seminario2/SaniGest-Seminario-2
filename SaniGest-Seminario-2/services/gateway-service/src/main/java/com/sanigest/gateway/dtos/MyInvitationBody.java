package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Pending invitation addressed to the authenticated user. Accepting it still requires the email's link (token). */
public record MyInvitationBody(String invitationId, long companyId, String companyName, String role,
                               Instant createdAt, Instant expiresAt) {}
