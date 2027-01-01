package com.sanigest.notification.policy;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.exceptions.NotificationRenderingException;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Classifies a delivery's failures and decides what to do with the notification. It reuses the existing classifications:
 * {@link MailDeliveryFailure.Disposition} (SMTP), {@link RenderingFailure} and {@link DecryptionFailure}.
 * <p>
 * <b>Backoff</b>: {@code base = min(maxBackoff, initialBackoff · 2^(attempts-1))} with <em>equal jitter</em>: the delay
 * is uniform in {@code [base/2, base]}, always positive and never greater than {@code maxBackoff}. Without overflows: the
 * factor is bounded before multiplying. With the initial configuration (5 attempts, 5 s, 5 min), before the jitter: 5 s,
 * 10 s, 20 s, 40 s and, after the fifth failure, FAILED.
 * <p>
 * {@code attempts} counts <b>claims</b> (including the current one), not SMTP connections: a claim abandoned before
 * sending also consumes an attempt, and a cycle never increments it twice.
 * <p>
 * A retry never extends the validity: if the next attempt would fall at or after {@code expiresAt}, the decision is to
 * expire now. An ambiguous result never becomes EXPIRED or FAILED: the expiration does not hide that the email may have
 * been sent.
 */
public class NotificationRetryPolicy {

    /** What we know after the failure. */
    public enum Kind {
        /** It was not sent and another attempt may work (Mailpit down, 4xx, key not available yet...). */
        RETRYABLE,
        /** It was not sent and repeating will not change the result (recipient, template, payload, integrity...). */
        PERMANENT,
        /** Sending started and the server may have accepted the message. */
        AMBIGUOUS,
        /** The invitation expired before being sent. */
        EXPIRED,
        /** Configuration decision (sending disabled): it was not sent and must not consume attempts. */
        CONFIGURATION,
        /** The claim is no longer the current one or the notification changed status: nothing is modified. */
        STALE
    }

    /** Phase in which an unclassified error occurred. */
    public enum Phase { BEFORE_DELIVERY, DURING_DELIVERY }

    /** Classified failure; {@code code} is a bounded code, without exception messages. */
    public record Classification(Kind kind, String code) {
        public Classification {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(code, "code");
        }
    }

    public sealed interface Decision permits Retry, Fail, Expire, Unknown, Discard {
        String code();
    }

    /** PROCESSING → PENDING at {@code nextAttemptAt}. {@code refundAttempt}: give back the consumed attempt. */
    public record Retry(Instant nextAttemptAt, Duration delay, String code, boolean refundAttempt) implements Decision {}

    /** PROCESSING → FAILED. */
    public record Fail(String code) implements Decision {}

    /** PROCESSING → EXPIRED (without an ambiguous external delivery). */
    public record Expire(String code) implements Decision {}

    /** PROCESSING → DELIVERY_UNKNOWN. */
    public record Unknown(String code) implements Decision {}

    /** Stale claim: nothing is written. */
    public record Discard(String code) implements Decision {}

    public static final String MAX_ATTEMPTS_EXCEEDED = "MAX_ATTEMPTS_EXCEEDED";
    public static final String NOTIFICATION_EXPIRED = "NOTIFICATION_EXPIRED";
    public static final String EXPIRES_BEFORE_RETRY = "EXPIRES_BEFORE_RETRY";

    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final int maxAttempts;
    private final boolean retryAmbiguousDelivery;
    private final DoubleSupplier random;

    public NotificationRetryPolicy(NotificationDeliveryProperties properties) {
        this(properties, () -> ThreadLocalRandom.current().nextDouble());
    }

    /** @param random values in {@code [0, 1)}; the tests fix it to get deterministic results */
    public NotificationRetryPolicy(NotificationDeliveryProperties properties, DoubleSupplier random) {
        Objects.requireNonNull(properties, "properties");
        this.initialBackoff = properties.initialBackoff();
        this.maxBackoff = properties.maxBackoff();
        this.maxAttempts = properties.maxAttempts();
        this.retryAmbiguousDelivery = properties.retryAmbiguousDelivery();
        this.random = Objects.requireNonNull(random, "random");
    }

    public boolean canRetry(int attempts) {
        return attempts < maxAttempts;
    }

    /**
     * @param attempts  claims counted, including the current one
     * @param error     classified failure
     * @param now       instant of the decision
     * @param expiresAt original validity, or {@code null}
     */
    public Decision decide(int attempts, Classification error, Instant now, Instant expiresAt) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(now, "now");
        return switch (error.kind()) {
            case STALE -> new Discard(error.code());
            case EXPIRED -> new Expire(error.code());
            case PERMANENT -> new Fail(error.code());
            case AMBIGUOUS -> retryAmbiguousDelivery && canRetry(attempts)
                && !expiresBefore(now.plus(backoffDelay(attempts)), expiresAt)
                ? retry(attempts, error.code(), now, expiresAt, false)
                : new Unknown(error.code());
            case CONFIGURATION -> {
                Instant next = now.plus(maxBackoff);
                yield expiresBefore(next, expiresAt)
                    ? new Expire(EXPIRES_BEFORE_RETRY)
                    : new Retry(next, maxBackoff, error.code(), true);
            }
            case RETRYABLE -> canRetry(attempts)
                ? retry(attempts, error.code(), now, expiresAt, true)
                : new Fail(boundedCode(MAX_ATTEMPTS_EXCEEDED + ":" + error.code()));
        };
    }

    private Decision retry(int attempts, String code, Instant now, Instant expiresAt, boolean expireIfLate) {
        Duration delay = withJitter(backoffDelay(attempts));
        Instant next = now.plus(delay);
        if (expireIfLate && expiresBefore(next, expiresAt)) {
            // Scheduling an attempt that could no longer be sent would be useless work.
            return new Expire(EXPIRES_BEFORE_RETRY);
        }
        return new Retry(next, delay, code, false);
    }

    private static boolean expiresBefore(Instant next, Instant expiresAt) {
        return expiresAt != null && !next.isBefore(expiresAt);
    }

    /** Exponential backoff without jitter, bounded and without overflow. */
    public Duration backoffDelay(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts must be at least 1");
        }
        int exponent = attempts - 1;
        if (exponent >= 62) {
            return maxBackoff;
        }
        long factor = 1L << exponent;
        long initialMillis = initialBackoff.toMillis();
        long maxMillis = maxBackoff.toMillis();
        if (initialMillis > maxMillis / factor) {
            return maxBackoff;
        }
        return Duration.ofMillis(Math.min(maxMillis, initialMillis * factor));
    }

    /** Uniform in {@code [base/2, base]}, at least 1 ms. */
    Duration withJitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double factor = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        long delay = half + Math.round((baseMillis - half) * factor);
        return Duration.ofMillis(Math.clamp(delay, 1, baseMillis));
    }

    /**
     * Classifies a failure. The service's controlled exceptions keep their classification; any other depends on the
     * phase: before starting SMTP it is recoverable (nothing left the process); during sending it is ambiguous.
     */
    public Classification classify(Throwable error, Phase phase) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(phase, "phase");
        if (error instanceof MailDeliveryException mail) {
            return classifyMail(mail.failure());
        }
        if (error instanceof NotificationRenderingException rendering) {
            return classifyRendering(rendering);
        }
        if (error instanceof InvitationDecryptionException decryption) {
            return classifyDecryption(decryption.failure());
        }
        String name = error.getClass().getSimpleName().isEmpty() ? "Anonymous" : error.getClass().getSimpleName();
        return phase == Phase.BEFORE_DELIVERY
            ? new Classification(Kind.RETRYABLE, boundedCode("UNEXPECTED_ERROR:" + name))
            : new Classification(Kind.AMBIGUOUS, boundedCode("UNEXPECTED_DELIVERY_ERROR:" + name));
    }

    static Classification classifyMail(MailDeliveryFailure failure) {
        return switch (failure.disposition()) {
            case TRANSIENT -> new Classification(Kind.RETRYABLE, failure.name());
            case PERMANENT -> new Classification(Kind.PERMANENT, failure.name());
            case UNKNOWN -> new Classification(Kind.AMBIGUOUS, failure.name());
            // Sending disabled: a configuration decision, not a failure of the notification. An unauthorized target
            // or rejected credentials are invalid SMTP configuration: permanent, another server is never tried.
            case CONFIGURATION -> failure == MailDeliveryFailure.MAIL_DISABLED
                ? new Classification(Kind.CONFIGURATION, failure.name())
                : new Classification(Kind.PERMANENT, failure.name());
        };
    }

    static Classification classifyRendering(NotificationRenderingException exception) {
        return switch (exception.failure()) {
            case NOTIFICATION_EXPIRED -> new Classification(Kind.EXPIRED, NOTIFICATION_EXPIRED);
            case NOTIFICATION_NOT_ELIGIBLE,
                NOTIFICATION_NOT_FOUND -> new Classification(Kind.STALE, exception.failure().name());
            case INVITATION_DECRYPTION_FAILED -> new Classification(exception.retryable() ? Kind.RETRYABLE
                : Kind.PERMANENT,
                exception.decryptionFailure() == null ? exception.failure().name()
                    : exception.failure().name() + ":" + exception.decryptionFailure().name());
            default -> new Classification(Kind.PERMANENT, exception.failure().name());
        };
    }

    static Classification classifyDecryption(DecryptionFailure failure) {
        return switch (failure) {
            case INVITATION_EXPIRED -> new Classification(Kind.EXPIRED, NOTIFICATION_EXPIRED);
            case NOTIFICATION_NOT_ELIGIBLE, NOTIFICATION_NOT_FOUND -> new Classification(Kind.STALE, failure.name());
            default -> new Classification(failure.retryable() ? Kind.RETRYABLE : Kind.PERMANENT,
                RenderingFailure.INVITATION_DECRYPTION_FAILED.name() + ":" + failure.name());
        };
    }

    private static String boundedCode(String code) {
        return code.length() <= 100 ? code : code.substring(0, 100);
    }
}
