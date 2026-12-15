package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Invitación pendiente dirigida al usuario autenticado. Aceptarla sigue exigiendo el enlace (token) del correo. */
public record MyInvitationBody(String invitationId, long companyId, String companyName, String role,
                               Instant createdAt, Instant expiresAt) {}
