package com.sanigest.notification.service;

import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transitions of a claimed notification, each in its own short transaction. All of them require
 * {@code status = PROCESSING} and the current {@code claimId} (fencing token): if they return {@code false}, the claim
 * was no longer the current one (lease recovered, notification closed) and the current status is not modified.
 * <p>
 * The fencing token protects the writes in PostgreSQL; it cannot retroactively cancel an SMTP conversation already
 * started.
 */
@Service
public class NotificationDeliveryStateService {

    /** Codes allowed in {@code last_error_code}: the service's enums and simple class names. */
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Za-z0-9_.:]{1," + Notification.LAST_ERROR_CODE_MAX + "}");
    /** {@code <uuid@domain>} as {@link SmtpEmailSender} generates it; any other form is not stored. */
    private static final Pattern SAFE_MESSAGE_ID = Pattern.compile("<[A-Za-z0-9._-]{1,128}@[A-Za-z0-9.-]{1,120}>");
    static final String UNKNOWN_ERROR = "UNKNOWN_ERROR";

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final Clock clock;

    public NotificationDeliveryStateService(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                            Clock clock) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Durably records that the SMTP operation is about to start. It checks the claim, the lease and the expiration
     * again. It must be committed <b>before</b> calling {@code EmailSender}.
     * <p>
     * If the process crashes after this commit and before talking to SMTP, the recovery will treat it as
     * DELIVERY_UNKNOWN: it is a conservative ambiguous state. This record reduces the uncertainty window, it does not
     * eliminate it.
     *
     * @return {@code false} if the claim is no longer valid, the lease expired or the notification expired
     */
    @Transactional
    public boolean markDeliveryStarted(UUID notificationId, UUID claimId) {
        return notifications.markDeliveryStarted(requireId(notificationId), claim(claimId), now());
    }

    /**
     * PROCESSING → SENT after the SMTP acceptance and, <b>in the same transaction</b>, deletion of the encrypted
     * material.
     * If either of the two fails, neither is committed (the already accepted email cannot be undone).
     */
    @Transactional
    public boolean markSent(UUID notificationId, UUID claimId, EmailDeliveryResult result) {
        Objects.requireNonNull(result, "result");
        Instant now = now();
        Instant sentAt = result.acceptedAt().truncatedTo(ChronoUnit.MICROS);
        boolean updated = notifications.markSent(requireId(notificationId), claim(claimId), sentAt,
            messageId(result.messageId()), now);
        if (updated) {
            payloads.clearProtectedData(notificationId, now);
        }
        return updated;
    }

    /**
     * PROCESSING → PENDING at {@code nextAttemptAt}. Only for failures in which it is known that the server did not
     * accept the
     * message: it resets the delivery start marker. It keeps the encrypted material for the next attempt.
     */
    @Transactional
    public boolean scheduleRetry(UUID notificationId, UUID claimId, Instant nextAttemptAt, String errorCode,
                                 boolean refundAttempt) {
        Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
        return notifications.scheduleRetry(requireId(notificationId), claim(claimId), nextAttemptAt,
            sanitize(errorCode),
            refundAttempt, now());
    }

    /** PROCESSING → FAILED. It keeps the historical record; the cleanup withdraws the encrypted material on expiry. */
    @Transactional
    public boolean markFailed(UUID notificationId, UUID claimId, String errorCode) {
        return notifications.markFailed(requireId(notificationId), claim(claimId), sanitize(errorCode), now());
    }

    /**
     * PROCESSING → EXPIRED and deletion of the encrypted material in the same transaction. It must only be called when
     * it is known that there is no ambiguous external delivery.
     */
    @Transactional
    public boolean markExpired(UUID notificationId, UUID claimId, String errorCode) {
        Instant now = now();
        boolean updated = notifications.markExpired(requireId(notificationId), claim(claimId), sanitize(errorCode),
            now);
        if (updated) {
            payloads.clearProtectedData(notificationId, now);
        }
        return updated;
    }

    /**
     * PROCESSING → DELIVERY_UNKNOWN. It is not rescheduled: the encrypted material is kept only until the
     * invitation expires (the cleanup withdraws it) for a possible authorized review; never to resend
     * automatically.
     */
    @Transactional
    public boolean markDeliveryUnknown(UUID notificationId, UUID claimId, String errorCode) {
        return notifications.markDeliveryUnknown(requireId(notificationId), claim(claimId), sanitize(errorCode), now());
    }

    /**
     * A lost claim received the SMTP acceptance after the recovery marked DELIVERY_UNKNOWN. It does not change the
     * status: it stores the Message-ID as sanitized evidence for an authorized review.
     */
    @Transactional
    public boolean recordLateAcceptance(UUID notificationId, EmailDeliveryResult result) {
        Objects.requireNonNull(result, "result");
        String messageId = messageId(result.messageId());
        return messageId != null && notifications.recordLateAcceptance(requireId(notificationId), messageId, now());
    }

    /** Only codes with safe characters; anything else is replaced, never stored as is. */
    public static String sanitize(String errorCode) {
        if (errorCode == null || !SAFE_CODE.matcher(errorCode).matches()) {
            return UNKNOWN_ERROR;
        }
        return errorCode;
    }

    public static String messageId(String value) {
        return value != null && value.length() <= Notification.SMTP_MESSAGE_ID_MAX && SAFE_MESSAGE_ID.matcher(value).matches()
            ? value : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static UUID requireId(UUID notificationId) {
        return Objects.requireNonNull(notificationId, "notificationId");
    }

    private static UUID claim(UUID claimId) {
        return Objects.requireNonNull(claimId, "claimId");
    }
}
