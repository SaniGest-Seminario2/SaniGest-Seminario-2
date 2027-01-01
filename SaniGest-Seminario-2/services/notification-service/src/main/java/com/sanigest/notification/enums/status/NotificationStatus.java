package com.sanigest.notification.enums.status;

/**
 * Delivery status of a notification. It is not the status of the business resource: an invitation can still be PENDING
 * in Company Service even though its email is SENT.
 * <ul>
 *   <li>{@link #PENDING}: recorded and available to be processed from {@code nextAttemptAt}.</li>
 *   <li>{@link #PROCESSING}: temporarily claimed by a worker (lease + claimId).</li>
 *   <li>{@link #SENT}: the SMTP server accepted the message (in development: Mailpit captured it). It does not imply
 *   delivery to a
 *       real mailbox, reading or an accepted invitation.</li>
 *   <li>{@link #FAILED}: permanent failure or retries exhausted.</li>
 *   <li>{@link #CANCELLED}: cancelled before being sent.</li>
 *   <li>{@link #EXPIRED}: it stopped being valid before being sent (without an ambiguous external delivery).</li>
 *   <li>{@link #DELIVERY_UNKNOWN}: the SMTP operation started and it is not known whether the server accepted the
 *   message (lost
 *       response, process crashed after starting to send, acceptance not recorded). It does <b>not</b> mean that the
 *       message
 *       failed. It is not retried automatically with the default policy so as not to duplicate emails.</li>
 * </ul>
 * SENT, FAILED, CANCELLED, EXPIRED and DELIVERY_UNKNOWN are terminal for automatic processing; FAILED and
 * DELIVERY_UNKNOWN can only be recovered with a future, explicit and authorized policy. DELIVERED, OPENED or BOUNCED do
 * not exist because no integrated provider makes it possible to verify them.
 */
public enum NotificationStatus {
    PENDING,
    PROCESSING,
    SENT,
    FAILED,
    CANCELLED,
    EXPIRED,
    DELIVERY_UNKNOWN;

    public boolean isTerminal() {
        return this == SENT || this == FAILED || this == CANCELLED || this == EXPIRED || this == DELIVERY_UNKNOWN;
    }
}
