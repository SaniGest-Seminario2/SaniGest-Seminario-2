package com.sanigest.notification.exceptions;

import java.util.Objects;
import java.util.OptionalInt;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;

/**
 * The email was not accepted by the SMTP server, or the result is unknown. Internal use: it is never exposed over
 * HTTP or gRPC.
 * <p>
 * The message is fixed per {@link MailDeliveryFailure}: it does not include recipient, subject, bodies, link, token,
 * host or credentials. <b>The cause is not chained</b>: Jakarta Mail's exceptions quote addresses and server
 * responses. Only the SMTP response code (if there was one) and the root cause's type (e.g.
 * {@code SocketTimeoutException}) are kept for diagnosis. Without the callers' stack trace, like the rest of the
 * service's controlled exceptions.
 */
public class MailDeliveryException extends RuntimeException {

    private final MailDeliveryFailure failure;
    private final Integer smtpReplyCode;
    private final String causeType;

    public MailDeliveryException(MailDeliveryFailure failure) {
        this(failure, null, null);
    }

    public MailDeliveryException(MailDeliveryFailure failure, Integer smtpReplyCode, String causeType) {
        super("Could not deliver the email to the SMTP server: " + Objects.requireNonNull(failure, "failure").name()
            + (smtpReplyCode == null ? "" : " (SMTP " + smtpReplyCode + ")"), null, false, false);
        this.failure = failure;
        this.smtpReplyCode = smtpReplyCode;
        this.causeType = causeType;
    }

    public MailDeliveryFailure failure() {
        return failure;
    }

    public MailDeliveryFailure.Disposition disposition() {
        return failure.disposition();
    }

    public boolean retryable() {
        return failure.retryable();
    }

    /** SMTP response code (e.g. 451, 550) when the server answered with one. */
    public OptionalInt smtpReplyCode() {
        return smtpReplyCode == null ? OptionalInt.empty() : OptionalInt.of(smtpReplyCode);
    }

    /** Simple name of the root cause's class, or {@code null}. Never its message. */
    public String causeType() {
        return causeType;
    }
}
