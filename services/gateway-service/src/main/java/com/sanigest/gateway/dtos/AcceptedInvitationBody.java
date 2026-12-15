package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Representación REST de una invitación aceptada. Solo metadatos: nunca el token, su hash, material cifrado, el
 * enlace ni el JWT. {@code membershipStatus} es el estado actual de la membresía; {@code userId} es el UUID interno
 * de User Service.
 */
public record AcceptedInvitationBody(
    String invitationId,
    String membershipId,
    Long companyId,
    String userId,
    String role,
    String membershipStatus,
    String invitationStatus,
    Instant acceptedAt
) {}
