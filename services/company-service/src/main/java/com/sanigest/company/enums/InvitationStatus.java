package com.sanigest.company.enums;

/**
 * Ciclo de vida de una invitación empresarial. Se persiste como texto (EnumType.STRING), nunca por ordinal.
 * <p>
 * Solo PENDING es no terminal. Una invitación ACCEPTED, EXPIRED o REVOKED nunca vuelve a PENDING:
 * para invitar de nuevo al destinatario se crea una invitación nueva.
 * <p>
 * No representa la entrega del correo (enviado, entregado, fallido): eso pertenece al futuro
 * Notification Service.
 */
public enum InvitationStatus {
    /** Pendiente de aceptación. */
    PENDING,
    /** Aceptada correctamente. Terminal. */
    ACCEPTED,
    /** Superó su fecha de expiración y así quedó registrada. Terminal. */
    EXPIRED,
    /** Anulada por un actor autorizado. Terminal. */
    REVOKED;

    public boolean isTerminal() {
        return this != PENDING;
    }
}
