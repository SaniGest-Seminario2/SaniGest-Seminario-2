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
 * Publica en Kafka los eventos del outbox con entrega <b>at-least-once</b>.
 * <ol>
 *   <li>Reclama como máximo la capacidad libre ({@code max-concurrency} menos las publicaciones en curso),
 *       en una transacción corta ({@link OutboxClaimService}).</li>
 *   <li>Publica cada evento en un executor dedicado y acotado, fuera de toda transacción, enviando el JSON
 *       almacenado tal cual, con {@code partitionKey} como clave y sin descifrar nada.</li>
 *   <li>Espera la confirmación de Kafka con {@code publish-timeout}.</li>
 *   <li>Registra el resultado en otra transacción corta ({@link OutboxStateService}), condicionada al
 *       {@code claimId}: un resultado de una reclamación ya sustituida se descarta.</li>
 * </ol>
 * Si el proceso cae entre la confirmación de Kafka y la actualización en PostgreSQL, el lease vence y el
 * evento se publica de nuevo con el mismo eventId: los consumidores deben deduplicar.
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
        // El timeout externo debe superar el tiempo en que Kafka resuelve el envío por sí mismo; si no,
        // casi todos los fallos serían timeouts ambiguos en lugar de errores concretos del cliente.
        Duration kafkaCompletion = kafkaProperties.producer().worstCaseCompletion();
        if (properties.publishTimeout().compareTo(kafkaCompletion) <= 0) {
            executor.shutdownNow();
            throw new IllegalArgumentException("company.outbox.publisher.publish-timeout debe superar "
                + "company.kafka.producer.max-block + delivery-timeout (" + kafkaCompletion + ")");
        }
    }

    /**
     * Las pruebas inyectan el {@code MessagingService} y el executor. El {@code Supplier} permite crear el
     * productor de forma perezosa: si Kafka no resuelve al arrancar, el servicio arranca igualmente.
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
     * Una ronda: reclama según la capacidad libre y encola la publicación de cada evento. No espera a Kafka.
     *
     * @return eventos reclamados en esta ronda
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
                    // Apagado en curso: el evento sigue PROCESSING y se recuperará al vencer su lease.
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
            // Sin productor no se reclama nada: no se consumen intentos mientras Kafka no es alcanzable.
            throttle.warn(log, "producer", "Outbox: productor Kafka no disponible ({}); se reintentará",
                error.getClass().getSimpleName());
            return null;
        }
    }

    /** Publica un evento y registra el resultado. Se ejecuta en el executor dedicado, sin transacción. */
    void process(OutboxClaimedEvent event, MessagingService service) {
        long start = System.nanoTime();
        Throwable failure = null;
        try {
            service.publishSerialized(event.topic(), event.partitionKey(), event.eventId().toString(), event.payload())
                .toCompletableFuture()
                .get(properties.publishTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            // Apagado forzado: no se marca nada; el lease vencerá y el evento se recuperará.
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
                // La confirmación llegó tarde: otro worker ya reclamó el evento (lo publicará otra vez) o ya lo
                // cerró. No se sobrescribe su estado.
                metrics.staleClaim();
                log.warn("Outbox: confirmación de una reclamación obsoleta descartada; eventId={}", event.eventId());
            }
        } catch (RuntimeException error) {
            // Kafka confirmó pero PostgreSQL no registró el resultado: el lease vencerá y el evento se volverá
            // a publicar con el mismo eventId (duplicado que el consumidor debe tolerar).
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

    /** Publicaciones en curso. */
    public int inFlight() {
        return properties.maxConcurrency() - slots.availablePermits();
    }

    // --- Ciclo de vida: Spring detiene los SmartLifecycle antes de destruir beans, así que las publicaciones
    // en curso terminan (o se interrumpen) antes de cerrar el productor Kafka.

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
        // La cola nunca supera max-concurrency: solo se encola lo que cabe en los permisos del semáforo.
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), factory);
    }
}
