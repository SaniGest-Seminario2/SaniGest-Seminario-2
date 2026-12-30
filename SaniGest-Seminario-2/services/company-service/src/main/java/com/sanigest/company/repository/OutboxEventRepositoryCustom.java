package com.sanigest.company.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.enums.OutboxStatus;

/**
 * Publisher operations on {@code outbox_events}, with conditional SQL. They all increment
 * {@code version} so as not to break the entity's optimistic locking. They must run within a
 * transaction ({@link OutboxClaimService} and {@link OutboxStateService} open them).
 */
public interface OutboxEventRepositoryCustom {

    /**
     * Claims up to {@code limit} eligible events with {@code FOR UPDATE SKIP LOCKED}: PENDING ones that
     * are due and PROCESSING ones with an expired lease, with {@code attempts < maxAttempts}. It assigns
     * them PROCESSING, a new {@code claim_id}, {@code workerId}, the lease and increments
     * {@code attempts}.
     */
    List<OutboxClaimedEvent> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit);

    /**
     * Moves to FAILED up to {@code limit} eligible events that already ran out of attempts (including
     * PROCESSING ones with an expired lease), so that none gets stuck. It returns each one's previous status.
     */
    List<OutboxStatus> failExhausted(Instant now, int maxAttempts, int limit);

    /** PROCESSING → PUBLISHED, only if {@code claimId} is the current claim. */
    boolean markPublished(UUID eventId, UUID claimId, Instant now);

    /** PROCESSING → PENDING with {@code nextAttemptAt}, only if {@code claimId} is the current claim. */
    boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String error, Instant now);

    /** PROCESSING → FAILED, only if {@code claimId} is the current claim. */
    boolean markFailed(UUID eventId, UUID claimId, String error, Instant now);
}
