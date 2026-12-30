package com.sanigest.company.messaging;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.sanigest.company.config.CompanyKafkaProperties;
import com.sanigest.messaging.kafka.contract.MessagingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import com.sanigest.company.config.OutboxPublisherProperties;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.service.OutboxClaimService;
import com.sanigest.company.utils.OutboxLogThrottle;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.policy.OutboxRetryPolicy;
import com.sanigest.company.service.OutboxStateService;

/**
 * Publishes the outbox events to Kafka with <b>at-least-once</b> delivery.
 * <ol>
 *   <li>It claims at most the free capacity ({@code max-concurrency} minus the publications in progress),
 *       in a short transaction ({@link OutboxClaimService}).</li>
 *   <li>It publishes each event on a dedicated, bounded executor, outside any transaction, sending the
 *   stored
 *       JSON as is, with {@code partitionKey} as the key and without decrypting anything.</li>
 *   <li>It waits for Kafka's confirmation with {@code publish-timeout}.</li>
 *   <li>It records the result in another short transaction ({@link OutboxStateService}), conditioned on
 *   the
 *       {@code claimId}: a result of an already replaced claim is discarded.</li>
 * </ol>
 * If the process crashes between Kafka's confirmation and the update in PostgreSQL, the lease expires and
 * the event is published again with the same eventId: consumers must deduplicate.
 */
@Component
public class OutboxPublisher implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final Supplier<MessagingService> messaging;
    private final OutboxClaimService claimService;
    private final OutboxStateService stateService;
    private final OutboxRetryPolicy retryPolicy;
    private final OutboxPublisherProperties properties;
    private final OutboxMetrics metrics;
    private final Clock clock;
    private final ExecutorService executor;
    private final Semaphore slots;
    private final OutboxLogThrottle throttle;
    private volatile boolean running;
    private volatile boolean stopping;

    @Autowired
    public OutboxPublisher(ObjectProvider<MessagingService> messaging, OutboxClaimService claimService,
                           OutboxStateService stateService, OutboxRetryPolicy retryPolicy,
                           OutboxPublisherProperties properties, CompanyKafkaProperties kafkaProperties,
                           OutboxMetrics metrics, Clock clock) {
        this(messaging::getObject, claimService, stateService, retryPolicy, properties, metrics, clock,
            newExecutor(properties.maxConcurrency()), new OutboxLogThrottle(Duration.ofMinutes(1), clock));
        // The external timeout must exceed the time in which Kafka resolves the send on its own;
        // otherwise, almost all failures would be ambiguous timeouts instead of specific client errors.
        Duration kafkaCompletion = kafkaProperties.producer().worstCaseCompletion();
        if (properties.publishTimeout().compareTo(kafkaCompletion) <= 0) {
            executor.shutdownNow();
            throw new IllegalArgumentException("company.outbox.publisher.publish-timeout debe superar "
                + "company.kafka.producer.max-block + delivery-timeout (" + kafkaCompletion + ")");
        }
    }

    /**
     * The tests inject the {@code MessagingService} and the executor. The {@code Supplier} allows creating
     * the producer lazily: if Kafka does not resolve on startup, the service starts anyway.
     */
    public OutboxPublisher(Supplier<MessagingService> messaging, OutboxClaimService claimService,
                    OutboxStateService stateService, OutboxRetryPolicy retryPolicy,
                    OutboxPublisherProperties properties, OutboxMetrics metrics, Clock clock,
                    ExecutorService executor, OutboxLogThrottle throttle) {
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.claimService = Objects.requireNonNull(claimService, "claimService");
        this.stateService = Objects.requireNonNull(stateService, "stateService");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.throttle = Objects.requireNonNull(throttle, "throttle");
        this.slots = new Semaphore(properties.maxConcurrency());
        this.running = true;
    }

    /**
     * One round: it claims according to the free capacity and queues each event's publication. It does not
     * wait for Kafka.
     *
     * @return events claimed in this round
     */
    public int publishAvailableEvents() {
        if (stopping) {
            return 0;
        }
        int limit = properties.claimLimit(slots.availablePermits());
        if (limit == 0 || !slots.tryAcquire(limit)) {
            return 0;
        }
        int reserved = limit;
        try {
            MessagingService service = obtainMessaging();
            if (service == null) {
                return 0;
            }
            List<OutboxClaimedEvent> claimed;
            try {
                claimed = claimService.claimAvailableEvents(limit);
            } catch (RuntimeException error) {
                throttle.warn(log, "claim", "Outbox: no se pudieron reclamar eventos ({})", error.getClass().getSimpleName());
                return 0;
            }
            for (OutboxClaimedEvent event : claimed) {
                try {
                    executor.execute(() -> {
                        try {
                            process(event, service);
                        } finally {
                            slots.release();
                        }
                    });
                    reserved--;
                } catch (RejectedExecutionException rejected) {
                    // Shutdown in progress: the event is still PROCESSING and will be recovered when its lease expires.
                    log.info("Outbox: publicación no iniciada por apagado; eventId={} se recuperará por lease", event.eventId());
                }
            }
            return claimed.size();
        } finally {
            if (reserved > 0) {
                slots.release(reserved);
            }
        }
    }

    private MessagingService obtainMessaging() {
        try {
            return messaging.get();
        } catch (RuntimeException error) {
            // Without a producer nothing is claimed: no attempts are consumed while Kafka is not reachable.
            throttle.warn(log, "producer", "Outbox: productor Kafka no disponible ({}); se reintentará",
                error.getClass().getSimpleName());
            return null;
        }
    }

    /** Publishes an event and records the result. It runs on the dedicated executor, without a transaction. */
    void process(OutboxClaimedEvent event, MessagingService service) {
        long start = System.nanoTime();
        Throwable failure = null;
        try {
            service.publishSerialized(event.topic(), event.partitionKey(), event.eventId().toString(), event.payload())
                .toCompletableFuture()
                .get(properties.publishTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            // Forced shutdown: nothing is marked; the lease will expire and the event will be recovered.
            Thread.currentThread().interrupt();
            metrics.publishDuration(elapsed(start), "interrupted");
            log.info("Outbox: publicación interrumpida; eventId={} se recuperará por lease", event.eventId());
            return;
        } catch (ExecutionException | TimeoutException error) {
            failure = error;
        } catch (RuntimeException error) {
            failure = error;
        }
        if (failure == null) {
            metrics.publishDuration(elapsed(start), "success");
            onPublished(event);
        } else {
            metrics.publishDuration(elapsed(start), "failure");
            onFailure(event, failure);
        }
    }

    private void onPublished(OutboxClaimedEvent event) {
        metrics.published();
        try {
            if (stateService.markPublished(event.eventId(), event.claimId())) {
                log.debug("Outbox: publicado eventId={} eventType={} attempts={}", event.eventId(), event.eventType(), event.attempts());
            } else {
                // The confirmation arrived late: another worker already claimed the event (it will publish it
                // again) or already closed it. Its status is not overwritten.
                metrics.staleClaim();
                log.warn("Outbox: confirmación de una reclamación obsoleta descartada; eventId={}", event.eventId());
            }
        } catch (RuntimeException error) {
            // Kafka confirmed but PostgreSQL did not record the result: the lease will expire and the event
            // will be published again with the same eventId (a duplicate the consumer must tolerate).
            throttle.warn(log, "state", "Outbox: no se pudo marcar PUBLISHED ({}); eventId={} se recuperará por lease",
                error.getClass().getSimpleName(), event.eventId());
        }
    }

    private void onFailure(OutboxClaimedEvent event, Throwable failure) {
        OutboxRetryPolicy.Classification classification = retryPolicy.classify(failure);
        OutboxRetryPolicy.Decision decision = retryPolicy.decide(event.attempts(), classification, clock.instant());
        try {
            switch (decision) {
                case OutboxRetryPolicy.Retry retry -> {
                    if (stateService.scheduleRetry(event.eventId(), event.claimId(), retry.nextAttemptAt(), retry.code())) {
                        metrics.retried(retry.code());
                        if (classification.kind() == OutboxRetryPolicy.Kind.OPERATIONAL) {
                            throttle.error(log, "operational:" + OutboxMetrics.tag(retry.code()),
                                "Outbox: error operativo de Kafka ({}); requiere revisión de configuración o permisos", retry.code());
                        } else {
                            throttle.warn(log, "retry:" + OutboxMetrics.tag(retry.code()),
                                "Outbox: publicación fallida ({}); reintento programado", retry.code());
                        }
                        log.debug("Outbox: reintento eventId={} attempts={} delay={}", event.eventId(), event.attempts(), retry.delay());
                    } else {
                        staleResult(event);
                    }
                }
                case OutboxRetryPolicy.Fail fail -> {
                    if (stateService.markFailed(event.eventId(), event.claimId(), fail.code())) {
                        metrics.failed(fail.code());
                        log.error("Outbox: evento en FAILED; eventId={} eventType={} aggregateType={} attempts={} error={}",
                            event.eventId(), event.eventType(), event.aggregateType(), event.attempts(), fail.code());
                    } else {
                        staleResult(event);
                    }
                }
            }
        } catch (RuntimeException error) {
            throttle.warn(log, "state", "Outbox: no se pudo registrar el fallo ({}); eventId={} se recuperará por lease",
                error.getClass().getSimpleName(), event.eventId());
        }
    }

    private void staleResult(OutboxClaimedEvent event) {
        metrics.staleClaim();
        log.warn("Outbox: resultado de una reclamación obsoleta descartado; eventId={}", event.eventId());
    }

    /** Publications in progress. */
    public int inFlight() {
        return properties.maxConcurrency() - slots.availablePermits();
    }

    // --- Life cycle: Spring stops the SmartLifecycles before destroying beans, so the publications in
    // progress finish (or are interrupted) before the Kafka producer is closed.

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        stopping = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("Outbox: publicaciones en curso sin terminar al apagar; se recuperarán por lease");
                executor.shutdownNow();
                executor.awaitTermination(1, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            running = false;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static Duration elapsed(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private static ExecutorService newExecutor(int threads) {
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "outbox-publisher-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        // The queue never exceeds max-concurrency: only what fits in the semaphore's permits is queued.
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), factory);
    }
}
