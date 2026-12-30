package com.sanigest.company.exceptions;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

/**
 * Invalid status transition of an invitation. The message is safe for the client: it never includes
 * tokens, hashes or identifiers.
 * <p>
 * It is classified as {@link ErrorCode#INVALID_ARGUMENT} because the shared catalog does not have a
 * failed precondition code yet; {@link #getReason()} lets future use cases tell the reason without
 * parsing the message.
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
