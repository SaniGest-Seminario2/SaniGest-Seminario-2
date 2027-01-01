package com.sanigest.outbox.worker;

import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.outbox.config.properties.OutboxProperties;
import com.sanigest.outbox.dtos.ClaimedMessage;
import com.sanigest.outbox.policy.OutboxRetryPolicy;
import com.sanigest.outbox.repository.OutboxRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes the outbox events to Kafka with <b>at-least-once</b> delivery. In each round:
 * <ol>
 *   <li>It claims a batch in a short transaction ({@code FOR UPDATE SKIP LOCKED}, lease and new {@code claim_id}).</li>
 *   <li>Outside any transaction it sends the stored JSON as is, with its partition key and the {@code eventId}
 *       as a header, and waits for the confirmations with {@code publish-timeout}.</li>
 *   <li>It records each result in its own transaction, conditional on the {@code claim_id}.</li>
 * </ol>
 * If the process dies between Kafka's confirmation and PostgreSQL's, the lease expires and the event is published again
 * with the same {@code eventId}: consumers deduplicate. Without a broker, the events wait in PENDING without consuming
 * attempts and the service keeps operating.
 */
public class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final Supplier<MessagingService> messagingFactory;
    private final OutboxRepository repository;
    private final TransactionTemplate transactions;
    private final OutboxRetryPolicy retryPolicy;
    private final OutboxProperties properties;
    private final Clock clock;
    private final String workerId;
    private ScheduledExecutorService scheduler;
    private MessagingService messaging;
    private volatile boolean running;

    public OutboxRelay(Supplier<MessagingService> messagingFactory, OutboxRepository repository,
                       TransactionTemplate transactions, OutboxRetryPolicy retryPolicy, OutboxProperties properties,
                       Clock clock) {
        this.messagingFactory = Objects.requireNonNull(messagingFactory, "messagingFactory");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.workerId = newWorkerId();
    }

    /**
     * A full round: claims, publishes and records results. The scheduler calls it; the tests call it directly.
     *
     * @return events claimed
     */
    public int publishAvailableEvents() {
        MessagingService service = obtainMessaging();
        if (service == null) {
            return 0;
        }
        Instant now = now();
        List<ClaimedMessage> claimed = transactions.execute(status -> {
            int failed = repository.failExhausted(now, properties.maxAttempts(), properties.batchSize());
            if (failed > 0) {
                log.error("Outbox: {} events moved to FAILED after exhausting their attempts; they need review", failed);
            }
            return repository.claim(workerId, now, now.plus(properties.leaseDuration()), properties.maxAttempts(),
                properties.batchSize());
        });
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        List<CompletableFuture<Void>> sends = new ArrayList<>(claimed.size());
        for (ClaimedMessage message : claimed) {
            sends.add(send(service, message));
        }
        long deadline = System.nanoTime() + properties.publishTimeout().toNanos();
        for (int i = 0; i < claimed.size(); i++) {
            ClaimedMessage message = claimed.get(i);
            try {
                sends.get(i).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                record(message, null);
            } catch (InterruptedException interrupted) {
                // Forced shutdown: the lease will expire and the pending events will be recovered.
                Thread.currentThread().interrupt();
                return claimed.size();
            } catch (ExecutionException | TimeoutException | RuntimeException error) {
                record(message, error);
            }
        }
        return claimed.size();
    }

    private static CompletableFuture<Void> send(MessagingService service, ClaimedMessage message) {
        try {
            return service.publishSerialized(message.topic(), message.partitionKey(), message.eventId().toString(),
                message.payload()).toCompletableFuture();
        } catch (RuntimeException error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    private void record(ClaimedMessage message, Throwable failure) {
        try {
            Boolean current = transactions.execute(status -> failure == null
                ? repository.markPublished(message.eventId(), message.claimId(), now())
                : recordFailure(message, failure));
            if (!Boolean.TRUE.equals(current)) {
                log.warn("Outbox: result of a stale claim discarded; eventId={}", message.eventId());
            } else if (failure == null) {
                log.debug("Outbox: published eventId={} eventType={}", message.eventId(), message.eventType());
            }
        } catch (RuntimeException error) {
            log.warn("Outbox: could not record the result ({}); eventId={} will be recovered by lease",
                error.getClass().getSimpleName(), message.eventId());
        }
    }

    private boolean recordFailure(ClaimedMessage message, Throwable failure) {
        return switch (retryPolicy.decide(message.attempts(), failure, now())) {
            case OutboxRetryPolicy.Retry retry -> {
                if (retry.operational()) {
                    log.error("Outbox: Kafka rejects the publication ({}); eventId={} attempt {}; its configuration or "
                        + "permissions need review", retry.code(), message.eventId(), message.attempts());
                } else {
                    log.warn("Outbox: publication failed ({}); eventId={} attempt {}; retry scheduled",
                        retry.code(), message.eventId(), message.attempts());
                }
                yield repository.scheduleRetry(message.eventId(), message.claimId(), retry.nextAttemptAt(),
                    retry.code(), now());
            }
            case OutboxRetryPolicy.Fail fail -> {
                log.error("Outbox: event in FAILED; eventId={} eventType={} attempts={} error={}",
                    message.eventId(), message.eventType(), message.attempts(), fail.code());
                yield repository.markFailed(message.eventId(), message.claimId(), fail.code(), now());
            }
        };
    }

    /** Creates the producer in the first round that needs it; if it fails (broker without DNS), the next one retries. */
    private synchronized MessagingService obtainMessaging() {
        if (messaging == null) {
            try {
                messaging = messagingFactory.get();
            } catch (RuntimeException error) {
                log.warn("Outbox: Kafka producer unavailable ({}); it will be retried", error.getClass().getSimpleName());
                return null;
            }
        }
        return messaging;
    }

    private void safeRound() {
        try {
            publishAvailableEvents();
        } catch (RuntimeException error) {
            // PostgreSQL down or another transient failure: the next round retries.
            log.warn("Outbox: round failed ({}); it will be retried", error.getClass().getSimpleName());
        }
    }

    @Override
    public synchronized void start() {
        if (running) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "outbox-relay");
            thread.setDaemon(true);
            return thread;
        });
        long interval = properties.pollInterval().toMillis();
        scheduler.scheduleWithFixedDelay(this::safeRound, interval, interval, TimeUnit.MILLISECONDS);
        running = true;
        log.info("Outbox: publisher started ({})", workerId);
    }

    /** Waits (bounded) for the round in progress and closes the producer. What is pending is recovered by lease. */
    @Override
    public synchronized void stop() {
        if (!running) return;
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            if (messaging != null) {
                messaging.close();
                messaging = null;
            }
            running = false;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** Unique per run: host (or container), PID and a random suffix. */
    static String newWorkerId() {
        String host = System.getenv().getOrDefault("HOSTNAME", "local").replaceAll("[^A-Za-z0-9._-]", "");
        if (host.isEmpty()) host = "local";
        if (host.length() > 40) host = host.substring(0, 40);
        return host + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
