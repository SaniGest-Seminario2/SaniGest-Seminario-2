package com.sanigest.notification.enums.failure;

/**
 * Controlled reason why an email was not accepted by the SMTP server. Bounded values: suitable as a metrics label
 * ({@code errorCategory}) and as a future {@code last_error_code}.
 * <p>
 * {@link #disposition()} guides the future worker; {@code EmailSender} never retries on its own.
 */
public enum MailDeliveryFailure {

    /** {@code notification.mail.enabled=false}: no connection was opened. */
    MAIL_DISABLED(Disposition.CONFIGURATION),
    /** Unauthorized SMTP target or inconsistent configuration; rejected before connecting. */
    INVALID_MAIL_CONFIGURATION(Disposition.CONFIGURATION),
    /** The server rejected the credentials (it does not apply to Mailpit; intended for future providers). */
    MAIL_AUTHENTICATION_FAILED(Disposition.CONFIGURATION),
    INVALID_RECIPIENT(Disposition.PERMANENT),
    INVALID_SUBJECT(Disposition.PERMANENT),
    INVALID_EMAIL_CONTENT(Disposition.PERMANENT),
    /** The MIME message could not be built. */
    MAIL_PREPARATION_FAILED(Disposition.PERMANENT),
    /** Connection refused, unresolvable host, SMTP greeting rejected or network down before transmitting. */
    MAIL_CONNECTION_FAILED(Disposition.TRANSIENT),
    /** Timed out while connecting or waiting for the server's greeting, before transmitting the message. */
    MAIL_CONNECTION_TIMEOUT(Disposition.TRANSIENT),
    /** SMTP 4xx response (e.g. 421, 450, 451, 452): the server did not accept the message for now. */
    MAIL_TEMPORARY_REJECTION(Disposition.TRANSIENT),
    /** SMTP 5xx response (e.g. 550, 553, 554) or address rejected without a code. */
    MAIL_PERMANENT_REJECTION(Disposition.PERMANENT),
    /**
     * Failure after starting the SMTP transaction (timeout or dropped connection while reading the response, failed
     * close after sending, unexpected error): the server <b>may</b> have accepted the message. Retrying may duplicate
     * the email.
     */
    MAIL_DELIVERY_UNKNOWN(Disposition.UNKNOWN);

    /** What we know about the message after the failure. */
    public enum Disposition {
        /** It was not sent. Fix the configuration; it is not a failure of the recipient or the content. */
        CONFIGURATION,
        /** It was not sent and repeating with the same data will not change the result. */
        PERMANENT,
        /** It was not accepted; a later attempt may succeed. */
        TRANSIENT,
        /** It may have been accepted: a new attempt may produce a duplicate email. */
        UNKNOWN
    }

    private final Disposition disposition;

    MailDeliveryFailure(Disposition disposition) {
        this.disposition = disposition;
    }

    public Disposition disposition() {
        return disposition;
    }

    /** {@code true} only if a later attempt can work without a known risk of duplication. */
    public boolean retryable() {
        return disposition == Disposition.TRANSIENT;
    }
}
