package com.sanigest.company.enums;

/**
 * Ciclo de vida de una invitación empresarial. Se persiste como texto (EnumType.STRING), nunca por ordinal.
 * <p>
 * Solo PENDING es no terminal. Una invitación ACCEPTED, EXPIRED, REVOKED o DECLINED nunca vuelve a PENDING:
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
    REVOKED,
    /**
     * Rechazada por su destinatario. Terminal: no crea membresía e impide aceptarla después. Para volver a invitar
     * se crea una invitación nueva (el índice único de PENDING solo cuenta pendientes).
     */
    DECLINED;

    public boolean isTerminal() {
        return this != PENDING;
    }
}
