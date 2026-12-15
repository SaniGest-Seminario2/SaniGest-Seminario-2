package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Resultado de rechazar una invitación: solo metadatos (sin token ni correo). */
public record DeclinedInvitationBody(String invitationId, long companyId, String status, Instant declinedAt) {
}
