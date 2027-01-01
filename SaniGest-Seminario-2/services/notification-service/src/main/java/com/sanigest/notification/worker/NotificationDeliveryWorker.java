package com.sanigest.notification.worker;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.mail.EmailSender;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.policy.NotificationRetryPolicy;
import com.sanigest.notification.policy.NotificationRetryPolicy.Classification;
import com.sanigest.notification.policy.NotificationRetryPolicy.Decision;
import com.sanigest.notification.policy.NotificationRetryPolicy.Discard;
import com.sanigest.notification.policy.NotificationRetryPolicy.Expire;
import com.sanigest.notification.policy.NotificationRetryPolicy.Fail;
import com.sanigest.notification.policy.NotificationRetryPolicy.Kind;
import com.sanigest.notification.policy.NotificationRetryPolicy.Phase;
import com.sanigest.notification.policy.NotificationRetryPolicy.Retry;
import com.sanigest.notification.policy.NotificationRetryPolicy.Unknown;
import com.sanigest.notification.service.NotificationClaimService;
import com.sanigest.notification.service.NotificationDeliveryDataLoader;
import com.sanigest.notification.service.NotificationDeliveryStateService;
import com.sanigest.notification.utils.logging.DeliveryLogThrottle;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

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

/**
 * Automatic delivery of pending notifications. It coordinates existing components; it does not render, decrypt, build
 * links or speak SMTP by itself.
 * <ol>
 *   <li><b>Round</b> ({@link #processAvailableNotifications}): it recovers abandoned claims, claims at most
 *       the free capacity ({@code max-concurrency} minus the deliveries in progress) in a short transaction
 *       ({@link NotificationClaimService}) and enqueues each one in a dedicated, bounded executor. It does not wait for
 *       SMTP.</li>
 *   <li><b>Delivery</b> ({@link #process}), without an open transaction: it validates validity; loads Notification and its
 *   payload
 *       ({@link NotificationDeliveryDataLoader}, read-only transaction); validates the claim; selects the
 *       renderer ({@link NotificationRendererRegistry}: COMPANY_INVITATION/EMAIL → {@code CompanyInvitationEmailRenderer},
 *       which decrypts with {@code NotificationSecretResolver} and builds the link); validates the validity again;
 *       records the start of SMTP in its own transaction; sends with {@link EmailSender}; records SENT and deletes the
 *       encrypted material in another transaction ({@link NotificationDeliveryStateService}).</li>
 *   <li><b>Failures</b>: they are classified ({@link NotificationRetryPolicy}) distinguishing failures before SMTP, SMTP
 *       failures with certain non-acceptance, ambiguous results and persistence failures after a confirmed
 *       acceptance.</li>
 * </ol>
 * <b>Guarantees</b>: SMTP does not offer exactly once. If Mailpit accepts the message and the process crashes before
 * recording SENT, the recovery leaves it as DELIVERY_UNKNOWN and does not resend it (default policy). The Inbox avoids
 * duplicating notifications because of repeated Kafka events, not all SMTP duplicates.
 * <p>
 * It only exists with {@code notification.delivery.enabled=true} and {@code notification.mail.enabled=true}; the SMTP
 * target (CAPTURE, authorized local host) is validated by {@code MailConfiguration} on startup and by
 * {@link SmtpEmailSender} before each send. Independent of the Kafka consumer: with Mailpit down, the Inbox keeps
 * recording notifications.
 * <p>
 * Logs: only notificationId, claimId, attempts, codes and Message-ID. Never recipient, token, link or content.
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

    /** The tests inject the executor (e.g. one that runs on the same thread). */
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
            .description("Deliveries in progress on this instance").register(metrics.registry());
        Gauge.builder(NotificationDeliveryMetrics.PREFIX + "capacity", this, worker -> worker.slots.availablePermits())
            .description("Free slots for new deliveries on this instance").register(metrics.registry());
    }

    /**
     * One round: it recovers abandoned claims, claims according to the free capacity and enqueues each delivery. It does
     * not wait for SMTP. Without sending enabled it claims nothing (it consumes no attempts).
     *
     * @return notifications claimed in this round
     */
    public int processAvailableNotifications() {
        if (stopping || !running || !deliveryAllowed()) {
            return 0;
        }
        try {
            claimService.recoverAbandoned();
        } catch (RuntimeException error) {
            throttle.warn(log, "recover", "Delivery: could not recover abandoned claims ({})",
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
                throttle.warn(log, "claim", "Delivery: could not claim notifications ({})",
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
                    // Shutdown in progress: it stays PROCESSING without an SMTP start and will be recovered when its lease
                    // expires.
                    log.info("Delivery: delivery not started due to shutdown; notificationId={} will be recovered by lease",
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

    /** Sending enabled in CAPTURE mode. The authorized local target is validated by MailConfiguration and SmtpEmailSender. */
    private boolean deliveryAllowed() {
        return mailProperties.enabled() && mailProperties.mode() == MailDeliveryMode.CAPTURE;
    }

    /** Processes a claimed notification. It runs in the dedicated executor, without an open transaction. */
    void process(ClaimedNotification claimed) {
        long start = System.nanoTime();
        String outcome;
        try {
            outcome = deliver(claimed);
        } catch (RuntimeException unexpected) {
            // Defense: no error must kill the thread or leave the slot taken. The lease will resolve the status.
            log.error("Delivery: unexpected error processing notificationId={} ({}); it will be recovered by lease",
                claimed.notificationId(), unexpected.getClass().getSimpleName());
            outcome = "ERROR";
        }
        metrics.recordDuration(outcome, Duration.ofNanos(System.nanoTime() - start));
    }

    private String deliver(ClaimedNotification claimed) {
        // 1. Validity before reading or decrypting anything.
        if (claimed.isExpired(clock.instant())) {
            return apply(claimed, expiredClassification(), false);
        }

        // 2-10. Loading, validation of the claim, renderer selection, decryption, link and rendering.
        RenderedEmail email;
        try {
            NotificationDeliveryData data = loader.load(claimed.notificationId());
            Classification invalid = validateClaim(claimed, data);
            if (invalid != null) {
                return apply(claimed, invalid, false);
            }
            if (data.expiresAt() != null && !clock.instant().isBefore(data.expiresAt())) {
                return apply(claimed, expiredClassification(), false);
            }
            email = renderers.render(data, claimed.claimId());
            if (claimed.isExpired(clock.instant())) {
                return apply(claimed, expiredClassification(), false);
            }
        } catch (RuntimeException error) {
            return apply(claimed, retryPolicy.classify(error, Phase.BEFORE_DELIVERY), false);
        }

        // 11. Durable record of the SMTP start (it checks claim, lease and validity again).
        boolean started;
        try {
            started = stateService.markDeliveryStarted(claimed.notificationId(), claimed.claimId());
        } catch (RuntimeException error) {
            // It is not known whether the commit reached PostgreSQL: it is not sent. scheduleRetry clears the marker;
            // if it cannot be written either, the lease will decide (DELIVERY_UNKNOWN if the marker was committed).
            return apply(claimed, new Classification(Kind.RETRYABLE,
                "DELIVERY_START_NOT_RECORDED:" + error.getClass().getSimpleName()), false);
        }
        if (!started) {
            if (claimed.isExpired(clock.instant())) {
                return apply(claimed, expiredClassification(), false);
            }
            return discardStale(claimed, "DELIVERY_START_REJECTED");
        }

        // 12-13. SMTP, without a transaction. The RenderedEmail is neither persisted nor logged.
        EmailDeliveryResult result;
        try {
            result = emailSender.send(email);
        } catch (RuntimeException error) {
            return apply(claimed, retryPolicy.classify(error, Phase.DURING_DELIVERY), true);
        }

        // 14-15. SENT + cleanup of the encrypted material, in one transaction.
        return recordAcceptance(claimed, result);
    }

    private String recordAcceptance(ClaimedNotification claimed, EmailDeliveryResult result) {
        try {
            if (stateService.markSent(claimed.notificationId(), claimed.claimId(), result)) {
                metrics.recordSent();
                log.info("Delivery: notification SENT (accepted by the SMTP server, mode {}); notificationId={}, "
                    + "attempts={}, messageId={}", result.mode(), claimed.notificationId(), claimed.attempts(),
                    result.messageId());
                return "SENT";
            }
            // The acceptance arrived when the claim was no longer the current one: the current status is not overwritten.
            metrics.recordStale();
            boolean evidence = stateService.recordLateAcceptance(claimed.notificationId(), result);
            log.warn("Delivery: SMTP acceptance of a stale claim; current status kept. notificationId={}, "
                + "claimId={}, messageId={}, evidenceRecorded={}", claimed.notificationId(), claimed.claimId(),
                result.messageId(), evidence);
            return "STALE";
        } catch (RuntimeException error) {
            // Mailpit accepted but PostgreSQL did not record SENT. It is not resent: when the lease expires, the
            // recorded delivery start takes the notification to DELIVERY_UNKNOWN.
            log.error("Delivery: email accepted by SMTP but SENT not recorded ({}); notificationId={}, messageId={}. "
                + "It will become DELIVERY_UNKNOWN when the lease expires", error.getClass().getSimpleName(),
                claimed.notificationId(), result.messageId());
            return "SENT_UNRECORDED";
        }
    }

    /** {@code null} if the claim is still the current one and the notification matches what was claimed. */
    private static Classification validateClaim(ClaimedNotification claimed, NotificationDeliveryData data) {
        if (data.status() != NotificationStatus.PROCESSING || !claimed.claimId().equals(data.claimId())) {
            return new Classification(Kind.STALE, "CLAIM_NO_LONGER_VALID");
        }
        if (data.type() != claimed.type() || data.channel() != claimed.channel()) {
            return new Classification(Kind.PERMANENT, "CLAIM_DATA_MISMATCH");
        }
        return null;
    }

    private static Classification expiredClassification() {
        return new Classification(Kind.EXPIRED, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
    }

    /**
     * Applies the policy's decision. {@code deliveryStarted}: the SMTP operation got to start; a decision to expire
     * is only possible then if the classification guarantees that the server did not accept the message.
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
                        yield discardStale(claimed, retry.code());
                    }
                    metrics.recordRetry(retry.code());
                    throttle.warn(log, "retry:" + NotificationDeliveryMetrics.safeTag(retry.code()),
                        "Delivery: delivery failed ({}); retry scheduled", retry.code());
                    log.debug("Delivery: retry notificationId={} attempts={} delay={}", claimed.notificationId(),
                        claimed.attempts(), retry.delay());
                    yield "RETRY";
                }
                case Fail fail -> {
                    if (!stateService.markFailed(claimed.notificationId(), claimed.claimId(), fail.code())) {
                        yield discardStale(claimed, fail.code());
                    }
                    metrics.recordFailure(fail.code());
                    log.error("Delivery: notification FAILED; notificationId={}, type={}, attempts={}, error={}",
                        claimed.notificationId(), claimed.type(), claimed.attempts(), fail.code());
                    yield "FAILED";
                }
                case Expire expire -> {
                    if (!stateService.markExpired(claimed.notificationId(), claimed.claimId(), expire.code())) {
                        yield discardStale(claimed, expire.code());
                    }
                    metrics.recordExpired("WORKER", 1);
                    log.info("Delivery: notification EXPIRED without being sent; notificationId={}, reason={}",
                        claimed.notificationId(), expire.code());
                    yield "EXPIRED";
                }
                case Unknown unknown -> {
                    if (!stateService.markDeliveryUnknown(claimed.notificationId(), claimed.claimId(), unknown.code())) {
                        yield discardStale(claimed, unknown.code());
                    }
                    metrics.recordUnknown(unknown.code());
                    log.error("Delivery: unknown SMTP result; notification DELIVERY_UNKNOWN without automatic resend "
                        + "(the email may have been sent). notificationId={}, attempts={}, reason={}",
                        claimed.notificationId(), claimed.attempts(), unknown.code());
                    yield "UNKNOWN";
                }
                case Discard discard -> discardStale(claimed, discard.code());
            };
        } catch (RuntimeException stateError) {
            throttle.warn(log, "state", "Delivery: could not record the result ({}); notificationId={} will "
                + "be recovered by lease", stateError.getClass().getSimpleName(), claimed.notificationId());
            return "STATE_ERROR";
        }
    }

    private String discardStale(ClaimedNotification claimed, String code) {
        metrics.recordStale();
        log.warn("Delivery: result of a stale claim discarded; notificationId={}, claimId={}, reason={}",
            claimed.notificationId(), claimed.claimId(), code);
        return "STALE";
    }

    /** Deliveries in progress. */
    public int inFlight() {
        return properties.maxConcurrency() - slots.availablePermits();
    }

    public boolean acceptingWork() {
        return running && !stopping;
    }

    // --- Life cycle. Spring stops the SmartLifecycles before destroying beans: the deliveries in progress finish (or
    // are abandoned) before the PostgreSQL pool is closed.

    @Override
    public void start() {
        running = true;
    }

    /**
     * Stops claiming, waits {@code shutdown-timeout} for the deliveries in progress and closes the executor. What is
     * not finished stays PROCESSING: without an SMTP start it will be claimed again; with one, it will become
     * DELIVERY_UNKNOWN. Something that may have been sent is never marked SENT or returned to PENDING.
     */
    @Override
    public void stop() {
        stopping = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("Delivery: deliveries in progress not finished at shutdown ({}); they will be resolved by lease", inFlight());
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
        // Bounded queue: the semaphore only lets through what fits in max-concurrency.
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(threads), factory);
    }
}
