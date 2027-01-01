package com.sanigest.notification.dtos;

import com.sanigest.notification.enums.type.MailDeliveryMode;

import java.time.Instant;
import java.util.Objects;

/**
 * The SMTP server <b>accepted</b> the message (250 response after {@code DATA}). Only that: it does not state that the
 * recipient received it, opened it, that it reached a real mailbox or that the invitation was accepted. In
 * {@link MailDeliveryMode#CAPTURE} mode it means that Mailpit captured the message.
 * <p>
 * Without token, link, HTML, text, recipient, credentials or payload: suitable for logs and for the future recording
 * of the notification's status.
 *
 * @param messageId  {@code Message-ID} header sent ({@code <uuid@sender-domain>}), without business data
 * @param acceptedAt instant at which the acceptance was received
 * @param mode       delivery mode it was sent with
 */
public record EmailDeliveryResult(String messageId, Instant acceptedAt, MailDeliveryMode mode) {

    public EmailDeliveryResult {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
        Objects.requireNonNull(mode, "mode");
    }
}
