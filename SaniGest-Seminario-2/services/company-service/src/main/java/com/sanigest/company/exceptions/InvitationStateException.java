package com.sanigest.company.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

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
        ALREADY_ACCEPTED("The invitation was already accepted"),
        REVOKED("The invitation was revoked"),
        EXPIRED("The invitation expired"),
        DECLINED("The invitation was declined"),
        NOT_EXPIRED("The invitation is still valid");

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
