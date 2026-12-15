package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Representación REST de una invitación recién registrada. Solo metadatos: nunca el token, su hash, material
 * cifrado ni el enlace de invitación. {@code status} es el estado de la invitación, no el de la entrega del correo.
 */
public record CompanyInvitationBody(
    String id,
    Long companyId,
    String email,
    String role,
    String status,
    String invitedBy,
    Instant createdAt,
    Instant expiresAt
) {}
