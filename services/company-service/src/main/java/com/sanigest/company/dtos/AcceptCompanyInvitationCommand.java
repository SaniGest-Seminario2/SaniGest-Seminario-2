package com.sanigest.company.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Solicitud interna para aceptar una invitación. Solo contiene lo que presenta el destinatario: el id de la
 * invitación y su token. El usuario sale de la identidad autenticada; la empresa y el rol, de la invitación
 * almacenada.
 * <p>
 * {@code token} es un secreto: no es un record (sin accesores ni {@code equals}/{@code hashCode} automáticos que
 * lo expongan), no es {@code Serializable} y {@link #toString()} lo oculta. Se conserva exactamente como llegó.
 */
public final class AcceptCompanyInvitationCommand {

    private final UUID invitationId;
    private final String token;

    public AcceptCompanyInvitationCommand(UUID invitationId, String token) {
        this.invitationId = Objects.requireNonNull(invitationId, "invitationId");
        this.token = Objects.requireNonNull(token, "token");
    }

    public UUID invitationId() {
        return invitationId;
    }

    /** El token original. Uso exclusivo de {@code AcceptInvitationService}; nunca registrarlo. */
    public String token() {
        return token;
    }

    @Override
    public String toString() {
        return "AcceptCompanyInvitationCommand[invitationId=" + invitationId + ", token=REDACTED]";
    }
}
