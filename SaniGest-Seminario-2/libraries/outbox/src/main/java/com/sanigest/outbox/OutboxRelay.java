package com.sanigest.outbox;

import com.sanigest.messaging.kafka.contract.MessagingService;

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
 * Publica en Kafka los eventos del outbox con entrega <b>at-least-once</b>. En cada ronda:
 * <ol>
 *   <li>Reclama un lote en una transacción corta ({@code FOR UPDATE SKIP LOCKED}, lease y {@code claim_id} nuevo).</li>
 *   <li>Fuera de toda transacción envía el JSON almacenado tal cual, con su clave de partición y el {@code eventId}
 *       como cabecera, y espera las confirmaciones con {@code publish-timeout}.</li>
 *   <li>Registra cada resultado en su propia transacción, condicionada al {@code claim_id}.</li>
 * </ol>
 * Si el proceso cae entre la confirmación de Kafka y la de PostgreSQL, el lease vence y el evento se publica otra vez
 * con el mismo {@code eventId}: los consumidores deduplican. Sin broker, los eventos esperan en PENDING sin consumir
 * intentos y el servicio sigue operando.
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
     * Una ronda completa: reclama, publica y registra resultados. La invoca el scheduler; las pruebas la llaman
     * directamente.
     *
     * @return eventos reclamados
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
                log.error("Outbox: {} eventos pasados a FAILED por agotar sus intentos; requieren revisión", failed);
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
                // Apagado forzado: el lease vencerá y los eventos pendientes se recuperarán.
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
                log.warn("Outbox: resultado de una reclamación obsoleta descartado; eventId={}", message.eventId());
            } else if (failure == null) {
                log.debug("Outbox: publicado eventId={} eventType={}", message.eventId(), message.eventType());
            }
        } catch (RuntimeException error) {
            log.warn("Outbox: no se pudo registrar el resultado ({}); eventId={} se recuperará por lease",
                error.getClass().getSimpleName(), message.eventId());
        }
    }

    private boolean recordFailure(ClaimedMessage message, Throwable failure) {
        return switch (retryPolicy.decide(message.attempts(), failure, now())) {
            case OutboxRetryPolicy.Retry retry -> {
                log.warn("Outbox: publicación fallida ({}); eventId={} intento {}; reintento programado",
                    retry.code(), message.eventId(), message.attempts());
                yield repository.scheduleRetry(message.eventId(), message.claimId(), retry.nextAttemptAt(),
                    retry.code(), now());
            }
            case OutboxRetryPolicy.Fail fail -> {
                log.error("Outbox: evento en FAILED; eventId={} eventType={} intentos={} error={}",
                    message.eventId(), message.eventType(), message.attempts(), fail.code());
                yield repository.markFailed(message.eventId(), message.claimId(), fail.code(), now());
            }
        };
    }

    /** Crea el productor en la primera ronda que lo necesita; si falla (broker sin DNS), la siguiente lo reintenta. */
    private synchronized MessagingService obtainMessaging() {
        if (messaging == null) {
            try {
                messaging = messagingFactory.get();
            } catch (RuntimeException error) {
                log.warn("Outbox: productor Kafka no disponible ({}); se reintentará", error.getClass().getSimpleName());
                return null;
            }
        }
        return messaging;
    }

    private void safeRound() {
        try {
            publishAvailableEvents();
        } catch (RuntimeException error) {
            // PostgreSQL caído u otro fallo transitorio: la siguiente ronda lo reintenta.
            log.warn("Outbox: ronda fallida ({}); se reintentará", error.getClass().getSimpleName());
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
        log.info("Outbox: publicador iniciado ({})", workerId);
    }

    /** Espera (acotado) la ronda en curso y cierra el productor. Lo pendiente se recupera por lease. */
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

    /** Único por ejecución: host (o contenedor), PID y un sufijo aleatorio. */
    static String newWorkerId() {
        String host = System.getenv().getOrDefault("HOSTNAME", "local").replaceAll("[^A-Za-z0-9._-]", "");
        if (host.isEmpty()) host = "local";
        if (host.length() > 40) host = host.substring(0, 40);
        return host + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
