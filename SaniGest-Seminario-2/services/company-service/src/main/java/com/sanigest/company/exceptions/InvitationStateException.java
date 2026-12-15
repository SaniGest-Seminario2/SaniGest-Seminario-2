package com.sanigest.company.exceptions;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

/**
 * Transición de estado inválida de una invitación. El mensaje es seguro para el cliente: nunca incluye
 * tokens, hashes ni identificadores.
 * <p>
 * Se clasifica como {@link ErrorCode#INVALID_ARGUMENT} porque el catálogo compartido todavía no tiene un
 * código de precondición fallida; {@link #getReason()} permite a los futuros casos de uso distinguir el
 * motivo sin analizar el mensaje.
 */
public class InvitationStateException extends ServiceException {

    public enum Reason {
        ALREADY_ACCEPTED("La invitación ya fue aceptada"),
        REVOKED("La invitación fue revocada"),
        EXPIRED("La invitación expiró"),
        DECLINED("La invitación fue rechazada"),
        NOT_EXPIRED("La invitación todavía está vigente");

        private final String message;

        Reason(String message) { this.message = message; }
    }

    private final Reason reason;

    public InvitationStateException(Reason reason) {
        super(ErrorCode.INVALID_ARGUMENT, reason.message);
        this.reason = reason;
    }

    public Reason getReason() { return reason; }
}
