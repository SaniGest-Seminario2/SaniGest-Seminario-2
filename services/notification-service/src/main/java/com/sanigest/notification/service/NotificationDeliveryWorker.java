package com.sanigest.notification.service;

import com.sanigest.notification.enums.MailDeliveryMode;
import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.config.NotificationMailProperties;
import com.sanigest.notification.policy.NotificationRetryPolicy.Classification;
import com.sanigest.notification.policy.NotificationRetryPolicy.Decision;
import com.sanigest.notification.policy.NotificationRetryPolicy.Discard;
import com.sanigest.notification.policy.NotificationRetryPolicy.Expire;
import com.sanigest.notification.policy.NotificationRetryPolicy.Fail;
import com.sanigest.notification.policy.NotificationRetryPolicy.Kind;
import com.sanigest.notification.policy.NotificationRetryPolicy.Phase;
import com.sanigest.notification.policy.NotificationRetryPolicy.Retry;
import com.sanigest.notification.policy.NotificationRetryPolicy.Unknown;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;

import io.micrometer.core.instrument.Gauge;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.mail.EmailSender;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.policy.NotificationRetryPolicy;
import com.sanigest.notification.templates.NotificationRendererRegistry;
import com.sanigest.notification.utils.DeliveryLogThrottle;

/**
 * Entrega automática de notificaciones pendientes. Coordina componentes existentes; no renderiza, no descifra, no
 * construye enlaces y no habla SMTP por sí mismo.
 * <ol>
 *   <li><b>Ronda</b> ({@link #processAvailableNotifications}): recupera reclamaciones abandonadas, reclama como máximo
 *       la capacidad libre ({@code max-concurrency} menos las entregas en curso) en una transacción corta
 *       ({@link NotificationClaimService}) y encola cada una en un executor dedicado y acotado. No espera a SMTP.</li>
 *   <li><b>Entrega</b> ({@link #process}), sin transacción abierta: valida vigencia; carga Notification y su payload
 *       ({@link NotificationDeliveryDataLoader}, transacción de solo lectura); valida la reclamación; selecciona el
 *       renderer ({@link NotificationRendererRegistry}: COMPANY_INVITATION/EMAIL → {@code CompanyInvitationEmailRenderer},
 *       que descifra con {@code NotificationSecretResolver} y construye el enlace); vuelve a validar la vigencia;
 *       registra el inicio de SMTP en su propia transacción; envía con {@link EmailSender}; registra SENT y elimina el
 *       material cifrado en otra transacción ({@link NotificationDeliveryStateService}).</li>
 *   <li><b>Fallos</b>: se clasifican ({@link NotificationRetryPolicy}) distinguiendo fallos anteriores a SMTP, fallos
 *       SMTP con no aceptación cierta, resultados ambiguos y fallos de persistencia tras una aceptación confirmada.</li>
 * </ol>
 * <b>Garantías</b>: SMTP no ofrece exactamente una vez. Si Mailpit acepta el mensaje y el proceso cae antes de registrar
 * SENT, la recuperación lo deja DELIVERY_UNKNOWN y no lo reenvía (política predeterminada). El Inbox evita duplicar
 * notificaciones por eventos Kafka repetidos, no todos los duplicados SMTP.
 * <p>
 * Solo existe con {@code notification.delivery.enabled=true} y {@code notification.mail.enabled=true}; el destino SMTP
 * (CAPTURE, host local autorizado) lo valida {@code MailConfiguration} al arrancar y {@link SmtpEmailSender} antes de cada
 * envío. Independiente del consumidor Kafka: con Mailpit caído, el Inbox sigue registrando notificaciones.
 * <p>
 * Logs: solo notificationId, claimId, intentos, códigos y Message-ID. Nunca destinatario, token, enlace ni contenido.
 */
@Component
@ConditionalOnProperty(prefix = "notification", name = {"delivery.enabled", "mail.enabled"}, havingValue = "true")
public class NotificationDeliveryWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryWorker.class);

    private final NotificationClaimService claimService;
    private final NotificationDeliveryStateService stateService;
    private final NotificationRetryPolicy retryPolicy;
    private final NotificationDeliveryDataLoader loader;
    private final NotificationRendererRegistry renderers;
    private final EmailSender emailSender;
    private final NotificationMailProperties mailProperties;
    private final NotificationDeliveryProperties properties;
    private final NotificationDeliveryMetrics metrics;
    private final Clock clock;
    private final ExecutorService executor;
    private final Semaphore slots;
    private final DeliveryLogThrottle throttle;
    private volatile boolean running;
    private volatile boolean stopping;

    @Autowired
    public NotificationDeliveryWorker(NotificationClaimService claimService, NotificationDeliveryStateService stateService,
                                      NotificationRetryPolicy retryPolicy, NotificationDeliveryDataLoader loader,
                                      NotificationRendererRegistry renderers, EmailSender emailSender,
                                      NotificationMailProperties mailProperties, NotificationDeliveryProperties properties,
                                      NotificationDeliveryMetrics metrics, Clock clock) {
        this(claimService, stateService, retryPolicy, loader, renderers, emailSender, mailProperties, properties, metrics,
            clock, newExecutor(properties.maxConcurrency()));
    }

    /** Las pruebas inyectan el executor (p. ej. uno que ejecuta en el mismo hilo). */
    public NotificationDeliveryWorker(NotificationClaimService claimService, NotificationDeliveryStateService stateService,
                                      NotificationRetryPolicy retryPolicy, NotificationDeliveryDataLoader loader,
                                      NotificationRendererRegistry renderers, EmailSender emailSender,
                                      NotificationMailProperties mailProperties, NotificationDeliveryProperties properties,
                                      NotificationDeliveryMetrics metrics, Clock clock, ExecutorService executor) {
        this.claimService = Objects.requireNonNull(claimService, "claimService");
        this.stateService = Objects.requireNonNull(stateService, "stateService");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.loader = Objects.requireNonNull(loader, "loader");
        this.renderers = Objects.requireNonNull(renderers, "renderers");
        this.emailSender = Objects.requireNonNull(emailSender, "emailSender");
        this.mailProperties = Objects.requireNonNull(mailProperties, "mailProperties");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.slots = new Semaphore(properties.maxConcurrency());
        this.throttle = new DeliveryLogThrottle(Duration.ofMinutes(1), clock);
        this.running = true;
        Gauge.builder(NotificationDeliveryMetrics.PREFIX + "in_flight", this, NotificationDeliveryWorker::inFlight)
            .description("Entregas en curso en esta instancia").register(metrics.registry());
        Gauge.builder(NotificationDeliveryMetrics.PREFIX + "capacity", this, w -> w.slots.availablePermits())
            .description("Huecos libres para nuevas entregas en esta instancia").register(metrics.registry());
    }

    /**
     * Una ronda: recupera reclamaciones abandonadas, reclama según la capacidad libre y encola cada entrega. No espera a
     * SMTP. Sin envío habilitado no reclama nada (no consume intentos).
     *
     * @return notificaciones reclamadas en esta ronda
     */
    public int processAvailableNotifications() {
        if (stopping || !running || !deliveryAllowed()) {
            return 0;
        }
        try {
            claimService.recoverAbandoned();
        } catch (RuntimeException error) {
            throttle.warn(log, "recover", "Delivery: no se pudieron recuperar reclamaciones abandonadas ({})",
                error.getClass().getSimpleName());
        }
        int limit = properties.claimLimit(slots.availablePermits());
        if (limit == 0 || !slots.tryAcquire(limit)) {
            return 0;
        }
        int reserved = limit;
        try {
            List<ClaimedNotification> claimed;
            try {
                claimed = claimService.claimAvailableNotifications(limit);
            } catch (RuntimeException error) {
                throttle.warn(log, "claim", "Delivery: no se pudieron reclamar notificaciones ({})",
                    error.getClass().getSimpleName());
                return 0;
            }
            for (ClaimedNotification notification : claimed) {
                try {
                    executor.execute(() -> {
                        try {
                            process(notification);
                        } finally {
                            slots.release();
                        }
                    });
                    reserved--;
                } catch (RejectedExecutionException rejected) {
                    // Apagado en curso: sigue PROCESSING sin inicio de SMTP y se recuperará al vencer su lease.
                    log.info("Delivery: entrega no iniciada por apagado; notificationId={} se recuperará por lease",
                        notification.notificationId());
                }
            }
            return claimed.size();
        } finally {
            if (reserved > 0) {
                slots.release(reserved);
            }
        }
    }

    /** Envío habilitado en modo CAPTURE. El destino local autorizado lo validan MailConfiguration y SmtpEmailSender. */
    private boolean deliveryAllowed() {
        return mailProperties.enabled() && mailProperties.mode() == MailDeliveryMode.CAPTURE;
    }

    /** Procesa una notificación reclamada. Se ejecuta en el executor dedicado, sin transacción abierta. */
    void process(ClaimedNotification claimed) {
        long start = System.nanoTime();
        String outcome;
        try {
            outcome = deliver(claimed);
        } catch (RuntimeException unexpected) {
            // Defensa: ningún error debe matar el hilo ni dejar el hueco ocupado. El lease resolverá el estado.
            log.error("Delivery: error inesperado procesando notificationId={} ({}); se recuperará por lease",
                claimed.notificationId(), unexpected.getClass().getSimpleName());
            outcome = "ERROR";
        }
        metrics.duration(outcome, Duration.ofNanos(System.nanoTime() - start));
    }

    private String deliver(ClaimedNotification claimed) {
        // 1. Vigencia antes de leer o descifrar nada.
        if (claimed.isExpired(clock.instant())) {
            return apply(claimed, expired(), false);
        }

        // 2-10. Carga, validación de la reclamación, selección de renderer, descifrado, enlace y renderizado.
        RenderedEmail email;
        try {
            NotificationDeliveryData data = loader.load(claimed.notificationId());
            Classification invalid = validateClaim(claimed, data);
            if (invalid != null) {
                return apply(claimed, invalid, false);
            }
            if (data.expiresAt() != null && !clock.instant().isBefore(data.expiresAt())) {
                return apply(claimed, expired(), false);
            }
            email = renderers.render(data, claimed.claimId());
            if (claimed.isExpired(clock.instant())) {
                return apply(claimed, expired(), false);
            }
        } catch (RuntimeException error) {
            return apply(claimed, retryPolicy.classify(error, Phase.BEFORE_DELIVERY), false);
        }

        // 11. Registro durable del inicio de SMTP (comprueba de nuevo reclamación, lease y vigencia).
        boolean started;
        try {
            started = stateService.markDeliveryStarted(claimed.notificationId(), claimed.claimId());
        } catch (RuntimeException error) {
            // No se sabe si el commit llegó a PostgreSQL: no se envía. scheduleRetry borra el marcador; si tampoco se
            // puede escribir, el lease decidirá (DELIVERY_UNKNOWN si el marcador quedó confirmado).
            return apply(claimed, new Classification(Kind.RETRYABLE,
                "DELIVERY_START_NOT_RECORDED:" + error.getClass().getSimpleName()), false);
        }
        if (!started) {
            if (claimed.isExpired(clock.instant())) {
                return apply(claimed, expired(), false);
            }
            return stale(claimed, "DELIVERY_START_REJECTED");
        }

        // 12-13. SMTP, sin transacción. El RenderedEmail no se persiste ni se registra.
        EmailDeliveryResult result;
        try {
            result = emailSender.send(email);
        } catch (RuntimeException error) {
            return apply(claimed, retryPolicy.classify(error, Phase.DURING_DELIVERY), true);
        }

        // 14-15. SENT + limpieza del material cifrado, en una transacción.
        return recordAcceptance(claimed, result);
    }

    private String recordAcceptance(ClaimedNotification claimed, EmailDeliveryResult result) {
        try {
            if (stateService.markSent(claimed.notificationId(), claimed.claimId(), result)) {
                metrics.sent();
                log.info("Delivery: notificación SENT (aceptada por el servidor SMTP, modo {}); notificationId={}, "
                    + "attempts={}, messageId={}", result.mode(), claimed.notificationId(), claimed.attempts(),
                    result.messageId());
                return "SENT";
            }
            // La aceptación llegó cuando la reclamación ya no era la vigente: no se sobrescribe el estado actual.
            metrics.stale();
            boolean evidence = stateService.recordLateAcceptance(claimed.notificationId(), result);
            log.warn("Delivery: aceptación SMTP de una reclamación obsoleta; estado actual conservado. notificationId={}, "
                + "claimId={}, messageId={}, evidenciaRegistrada={}", claimed.notificationId(), claimed.claimId(),
                result.messageId(), evidence);
            return "STALE";
        } catch (RuntimeException error) {
            // Mailpit aceptó pero PostgreSQL no registró SENT. No se reenvía: al vencer el lease, el inicio de entrega
            // registrado lleva la notificación a DELIVERY_UNKNOWN.
            log.error("Delivery: correo aceptado por SMTP pero SENT no registrado ({}); notificationId={}, messageId={}. "
                + "Quedará DELIVERY_UNKNOWN al vencer el lease", error.getClass().getSimpleName(),
                claimed.notificationId(), result.messageId());
            return "SENT_UNRECORDED";
        }
    }

    /** {@code null} si la reclamación sigue siendo la vigente y la notificación coincide con lo reclamado. */
    private static Classification validateClaim(ClaimedNotification claimed, NotificationDeliveryData data) {
        if (data.status() != NotificationStatus.PROCESSING || !claimed.claimId().equals(data.claimId())) {
            return new Classification(Kind.STALE, "CLAIM_NO_LONGER_VALID");
        }
        if (data.type() != claimed.type() || data.channel() != claimed.channel()) {
            return new Classification(Kind.PERMANENT, "CLAIM_DATA_MISMATCH");
        }
        return null;
    }

    private static Classification expired() {
        return new Classification(Kind.EXPIRED, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
    }

    /**
     * Aplica la decisión de la política. {@code deliveryStarted}: la operación SMTP llegó a empezar; una decisión de
     * expirar solo es posible entonces si la clasificación garantiza que el servidor no aceptó el mensaje.
     */
    private String apply(ClaimedNotification claimed, Classification error, boolean deliveryStarted) {
        Decision decision = retryPolicy.decide(claimed.attempts(), error, clock.instant(), claimed.expiresAt());
        if (deliveryStarted && decision instanceof Expire && error.kind() != Kind.RETRYABLE
            && error.kind() != Kind.CONFIGURATION) {
            decision = new Unknown(error.code());
        }
        try {
            return switch (decision) {
                case Retry retry -> {
                    if (!stateService.scheduleRetry(claimed.notificationId(), claimed.claimId(), retry.nextAttemptAt(),
                        retry.code(), retry.refundAttempt())) {
                        yield stale(claimed, retry.code());
                    }
                    metrics.retried(retry.code());
                    throttle.warn(log, "retry:" + NotificationDeliveryMetrics.tag(retry.code()),
                        "Delivery: entrega fallida ({}); reintento programado", retry.code());
                    log.debug("Delivery: reintento notificationId={} attempts={} delay={}", claimed.notificationId(),
                        claimed.attempts(), retry.delay());
                    yield "RETRY";
                }
                case Fail fail -> {
                    if (!stateService.markFailed(claimed.notificationId(), claimed.claimId(), fail.code())) {
                        yield stale(claimed, fail.code());
                    }
                    metrics.failed(fail.code());
                    log.error("Delivery: notificación FAILED; notificationId={}, type={}, attempts={}, error={}",
                        claimed.notificationId(), claimed.type(), claimed.attempts(), fail.code());
                    yield "FAILED";
                }
                case Expire expire -> {
                    if (!stateService.markExpired(claimed.notificationId(), claimed.claimId(), expire.code())) {
                        yield stale(claimed, expire.code());
                    }
                    metrics.expired("WORKER", 1);
                    log.info("Delivery: notificación EXPIRED sin enviarse; notificationId={}, reason={}",
                        claimed.notificationId(), expire.code());
                    yield "EXPIRED";
                }
                case Unknown unknown -> {
                    if (!stateService.markDeliveryUnknown(claimed.notificationId(), claimed.claimId(), unknown.code())) {
                        yield stale(claimed, unknown.code());
                    }
                    metrics.unknown(unknown.code());
                    log.error("Delivery: resultado SMTP desconocido; notificación DELIVERY_UNKNOWN sin reenvío automático "
                        + "(el correo pudo enviarse). notificationId={}, attempts={}, reason={}",
                        claimed.notificationId(), claimed.attempts(), unknown.code());
                    yield "UNKNOWN";
                }
                case Discard discard -> stale(claimed, discard.code());
            };
        } catch (RuntimeException stateError) {
            throttle.warn(log, "state", "Delivery: no se pudo registrar el resultado ({}); notificationId={} se "
                + "recuperará por lease", stateError.getClass().getSimpleName(), claimed.notificationId());
            return "STATE_ERROR";
        }
    }

    private String stale(ClaimedNotification claimed, String code) {
        metrics.stale();
        log.warn("Delivery: resultado de una reclamación obsoleta descartado; notificationId={}, claimId={}, reason={}",
            claimed.notificationId(), claimed.claimId(), code);
        return "STALE";
    }

    /** Entregas en curso. */
    public int inFlight() {
        return properties.maxConcurrency() - slots.availablePermits();
    }

    public boolean acceptingWork() {
        return running && !stopping;
    }

    // --- Ciclo de vida. Spring detiene los SmartLifecycle antes de destruir beans: las entregas en curso terminan (o
    // se abandonan) antes de cerrar el pool de PostgreSQL.

    @Override
    public void start() {
        running = true;
    }

    /**
     * Deja de reclamar, espera {@code shutdown-timeout} a las entregas en curso y cierra el executor. Lo no terminado
     * queda PROCESSING: sin inicio de SMTP se reclamará de nuevo; con inicio, quedará DELIVERY_UNKNOWN. Nunca se marca
     * SENT ni se devuelve a PENDING algo que pudo enviarse.
     */
    @Override
    public void stop() {
        stopping = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("Delivery: entregas en curso sin terminar al apagar ({}); se resolverán por lease", inFlight());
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

    private static ExecutorService newExecutor(int threads) {
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "notification-delivery-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        // Cola acotada: el semáforo solo deja encolar lo que cabe en max-concurrency.
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(threads), factory);
    }
}
