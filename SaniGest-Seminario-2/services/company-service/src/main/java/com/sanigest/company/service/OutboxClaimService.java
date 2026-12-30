package com.sanigest.company.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.config.OutboxPublisherProperties;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;
import com.sanigest.company.repository.OutboxEventRepository;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.policy.OutboxRetryPolicy;

/**
 * Claims events in a short transaction that ends before publishing to Kafka. It only claims; it does not
 * publish.
 * <p>
 * In the same transaction it moves to FAILED the due events that already ran out of attempts (including
 * PROCESSING ones with an expired lease), so that none gets stuck indefinitely.
 */
@Service
public class OutboxClaimService {

    private static final Logger log = LoggerFactory.getLogger(OutboxClaimService.class);

    private final OutboxEventRepository repository;
    private final OutboxPublisherProperties properties;
    private final OutboxMetrics metrics;
    private final Clock clock;
    private final String workerId;

    @Autowired
    public OutboxClaimService(OutboxEventRepository repository, OutboxPublisherProperties properties,
                              OutboxMetrics metrics, Clock clock) {
        this(repository, properties, metrics, clock, newWorkerId());
    }

    OutboxClaimService(OutboxEventRepository repository, OutboxPublisherProperties properties,
                       OutboxMetrics metrics, Clock clock, String workerId) {
        this.repository = repository;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        if (workerId == null || workerId.isBlank() || workerId.length() > OutboxEvent.LOCKED_BY_MAX) {
            throw new IllegalArgumentException("workerId is not valid");
        }
        this.workerId = workerId;
    }

    /**
     * Claims up to {@code limit} events. On return, the transaction is already committed: the events are
     * PROCESSING with a lease, a new {@code claimId} and {@code attempts} incremented.
     */
    @Transactional
    public List<OutboxClaimedEvent> claimAvailableEvents(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        failExhausted(now, limit);
        List<OutboxClaimedEvent> claimed = repository.claim(
            workerId, now, now.plus(properties.leaseDuration()), properties.maxAttempts(), limit);
        if (!claimed.isEmpty()) {
            int reclaimed = (int) claimed.stream().filter(OutboxClaimedEvent::reclaimedAfterExpiry).count();
            metrics.claimed(claimed.size(), reclaimed);
            if (reclaimed > 0) {
                log.warn("Outbox: {} events recovered after their lease expired (possible duplicate publication)", reclaimed);
            }
            log.debug("Outbox: {} events claimed by {}", claimed.size(), workerId);
        }
        return claimed;
    }

    private void failExhausted(Instant now, int limit) {
        List<OutboxStatus> previous = repository.failExhausted(now, properties.maxAttempts(), limit);
        if (previous.isEmpty()) {
            return;
        }
        int stale = (int) previous.stream().filter(OutboxStatus.PROCESSING::equals).count();
        metrics.processingStale(stale);
        for (OutboxStatus status : previous) {
            metrics.failed(status == OutboxStatus.PROCESSING ? "LEASE_EXPIRED_MAX_ATTEMPTS" : OutboxRetryPolicy.MAX_ATTEMPTS_EXCEEDED);
        }
        log.error("Outbox: {} events moved to FAILED after exhausting their attempts ({} with an expired lease); they need review",
            previous.size(), stale);
    }

    public String workerId() {
        return workerId;
    }

    /** Unique per process run: host (or container), PID and a random suffix. */
    public static String newWorkerId() {
        String host = System.getenv().getOrDefault("HOSTNAME", "local").replaceAll("[^A-Za-z0-9._-]", "");
        if (host.isEmpty()) {
            host = "local";
        }
        if (host.length() > 40) {
            host = host.substring(0, 40);
        }
        return host + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
