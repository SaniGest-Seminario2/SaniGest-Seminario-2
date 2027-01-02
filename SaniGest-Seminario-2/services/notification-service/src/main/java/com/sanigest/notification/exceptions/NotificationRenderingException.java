package com.sanigest.notification.exceptions;

import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.enums.failure.RenderingFailure;

import java.util.Objects;

/**
 * A notification's content could not be prepared. Internal use: it is never exposed over HTTP or gRPC.
 * <p>
 * The message is fixed per {@link RenderingFailure}: it does not include tokens, links, HTML, rendered text, emails
 * or company names. The cause is not chained (Thymeleaf, SpEL or Jackson exceptions may quote fragments of the
 * content) and the callers' stack trace is not captured so as not to bloat the logs.
 */
public class NotificationRenderingException extends RuntimeException {

    private final RenderingFailure failure;
    private final boolean retryable;
    private final DecryptionFailure decryptionFailure;

    public NotificationRenderingException(RenderingFailure failure) {
        this(failure, false, null);
    }

    public NotificationRenderingException(RenderingFailure failure, boolean retryable, DecryptionFailure decryptionFailure) {
        super("Could not prepare the notification: " + Objects.requireNonNull(failure, "failure").name()
            + (decryptionFailure == null ? "" : " (" + decryptionFailure.name() + ")"), null, false, false);
        this.failure = failure;
        this.retryable = retryable;
        this.decryptionFailure = decryptionFailure;
    }

    public RenderingFailure failure() {
        return failure;
    }

    /** {@code true} only if the reason can be fixed without touching the notification (e.g. key not provisioned). */
    public boolean retryable() {
        return retryable;
    }

    /** Reason of the decryption when {@link #failure()} is {@link RenderingFailure#INVITATION_DECRYPTION_FAILED}. */
    public DecryptionFailure decryptionFailure() {
        return decryptionFailure;
    }
}
