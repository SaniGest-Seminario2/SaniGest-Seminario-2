package com.sanigest.notification.repository.custom;

import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.enums.status.NotificationStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Operations of the Delivery Worker on {@code notifications}, with conditional SQL. All of them increment
 * {@code version} so as not to break the entity's optimistic locking and none loads entities (no outdated persistence
 * context remains). They must run within a transaction: {@code NotificationClaimService} and
 * {@code NotificationDeliveryStateService} open them.
 * <p>
 * <b>Fencing</b>: a worker's transitions require {@code status = 'PROCESSING' AND claim_id = :claimId}. They return
 * {@code false} if the claim is no longer the current one; in that case they modify nothing.
 */
public interface NotificationRepositoryCustom {

    /**
     * Claims up to {@code limit} notifications with {@code FOR UPDATE SKIP LOCKED}, in
     * {@code (next_attempt_at, created_at, id)} order: PENDING ones that are due and PROCESSING ones with an expired
     * lease that had <b>not</b> started SMTP, always with {@code attempts < maxAttempts} and still valid
     * ({@code expires_at > now}). It assigns them PROCESSING, {@code workerId}, a new {@code claim_id} and the lease,
     * and increments {@code attempts}.
     */
    List<ClaimedNotification> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit);

    /**
     * Optional policy ({@code retry-ambiguous-delivery=true}): it returns to PENDING the PROCESSING ones with an expired
     * lease that had started SMTP, still valid and with attempts left. It may duplicate emails.
     *
     * @return affected rows
     */
    int requeueAbandonedDeliveries(Instant now, int maxAttempts, int limit);

    /**
     * PROCESSING with an expired lease that had started SMTP → DELIVERY_UNKNOWN (the email may have been sent).
     * It applies even if the invitation has expired: the expiration does not hide an ambiguous delivery.
     *
     * @return affected rows
     */
    int markAbandonedDeliveriesUnknown(Instant now, int limit);

    /**
     * Expired ones without an ambiguous external delivery → EXPIRED: PENDING with {@code expires_at <= now} and
     * PROCESSING with an expired lease that did not start SMTP.
     *
     * @return expired ids (to delete their encrypted material in the same transaction)
     */
    List<UUID> expireUndelivered(Instant now, int limit);

    /**
     * Eligible ones that exhausted their attempts (PENDING that are due or PROCESSING abandoned before SMTP)
     * → FAILED.
     *
     * @return previous status of each one
     */
    List<NotificationStatus> failExhausted(Instant now, int maxAttempts, int limit);

    /**
     * Records that the SMTP operation is about to start: only with the current claim, the lease not expired, the
     * notification not expired and without a previous start.
     */
    boolean markDeliveryStarted(UUID id, UUID claimId, Instant now);

    /** PROCESSING → SENT with the SMTP acceptance. It releases the lease and clears the last error. */
    boolean markSent(UUID id, UUID claimId, Instant sentAt, String smtpMessageId, Instant now);

    /**
     * PROCESSING → PENDING with {@code nextAttemptAt}. Only for failures with certain non-acceptance: it clears
     * {@code delivery_started_at}. {@code refundAttempt} gives back the consumed attempt (configuration decisions).
     */
    boolean scheduleRetry(UUID id, UUID claimId, Instant nextAttemptAt, String errorCode, boolean refundAttempt, Instant now);

    /** PROCESSING → FAILED. It keeps {@code delivery_started_at} for traceability. */
    boolean markFailed(UUID id, UUID claimId, String errorCode, Instant now);

    /** PROCESSING → EXPIRED. Only if it is known that the SMTP server did not accept the message; it clears {@code delivery_started_at}. */
    boolean markExpired(UUID id, UUID claimId, String errorCode, Instant now);

    /** PROCESSING → DELIVERY_UNKNOWN. It requires a recorded delivery start. */
    boolean markDeliveryUnknown(UUID id, UUID claimId, String errorCode, Instant now);

    /**
     * Late result: a lost claim received the SMTP acceptance after the notification moved to DELIVERY_UNKNOWN. It
     * does not change the status; it stores the Message-ID as evidence for an authorized review.
     */
    boolean recordLateAcceptance(UUID id, String smtpMessageId, Instant now);
}
