package com.sanigest.company.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.repository.OutboxEventRepository;

/**
 * Records the result of a publication, each one in its own short transaction. All the updates require
 * {@code status = PROCESSING} and the current {@code claimId} (fencing token): if they return {@code false},
 * the claim was no longer the current one (lease recovered by another worker, or event already closed) and the
 * current status is not modified.
 */
@Service
public class OutboxStateService {

    /** Codes allowed in {@code last_error}: no free spaces or arbitrary exception text. */
    private static final Pattern SAFE_ERROR = Pattern.compile("[A-Za-z0-9_.:=$ -]{1,200}");
    static final String UNKNOWN_ERROR = "UNKNOWN";

    private final OutboxEventRepository repository;
    private final Clock clock;

    public OutboxStateService(OutboxEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public boolean markPublished(UUID eventId, UUID claimId) {
        return repository.markPublished(id(eventId), claim(claimId), now());
    }

    @Transactional
    public boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String errorCode) {
        Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
        return repository.scheduleRetry(id(eventId), claim(claimId), nextAttemptAt, sanitize(errorCode), now());
    }

    @Transactional
    public boolean markFailed(UUID eventId, UUID claimId, String errorCode) {
        return repository.markFailed(id(eventId), claim(claimId), sanitize(errorCode), now());
    }

    /** Only codes with safe characters; anything else is replaced, never stored as is. */
    public static String sanitize(String errorCode) {
        if (errorCode == null || !SAFE_ERROR.matcher(errorCode).matches()) {
            return UNKNOWN_ERROR;
        }
        return errorCode;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static UUID id(UUID eventId) {
        return Objects.requireNonNull(eventId, "eventId");
    }

    private static UUID claim(UUID claimId) {
        return Objects.requireNonNull(claimId, "claimId");
    }
}
