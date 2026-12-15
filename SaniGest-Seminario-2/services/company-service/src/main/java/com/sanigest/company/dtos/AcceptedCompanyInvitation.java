package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Resultado interno de aceptar una invitación: solo metadatos, sin token, hash ni correo. No es un contrato REST
 * ni Protobuf. {@code membershipStatus} es el estado <b>actual</b> de la membresía (una repetición idempotente
 * no lo presenta como ACTIVE si fue suspendida después).
 *
 * @param replayed {@code true} si la invitación ya estaba aceptada por este mismo usuario y no hubo efectos nuevos
 */
public record AcceptedCompanyInvitation(
    UUID invitationId,
    UUID membershipId,
    Long companyId,
    UUID userId,
    CompanyRole role,
    MembershipStatus membershipStatus,
    InvitationStatus invitationStatus,
    Instant acceptedAt,
    boolean replayed
) {
    public AcceptedCompanyInvitation {
        Objects.requireNonNull(invitationId, "invitationId");
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(membershipStatus, "membershipStatus");
        Objects.requireNonNull(invitationStatus, "invitationStatus");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
    }
}
