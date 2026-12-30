package com.sanigest.company.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.AuthenticationException;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.sanigest.company.config.OutboxPublisherProperties;

/**
 * Classifies publication errors and decides between retrying or moving to FAILED.
 * <p>
 * Bounded exponential backoff: {@code base = min(maxBackoff, initialBackoff · 2^(attempts-1))}, with <em>equal
 * jitter</em>: the final delay is uniform in {@code [base/2, base]}, always positive and never greater than
 * {@code maxBackoff}. {@code attempts} is the event's number of claims (including the current one).
 * <ul>
 *   <li>{@link Kind#RETRYABLE}: transient failures (timeout, network, broker unavailable).</li>
 *   <li>{@link Kind#OPERATIONAL}: authentication/authorization or other non-transient Kafka errors.
 *       They require an alert; they are retried with the maximum backoff and are still limited by
 *       {@code max-attempts},
 *       so as neither to spend attempts quickly nor to retry endlessly.</li>
 *   <li>{@link Kind#PERMANENT}: invalid payload, invalid topic, record too large or serialization.
 *       Retrying does not change the result: immediate FAILED.</li>
 * </ul>
 */
@Component
public class OutboxRetryPolicy {

    public enum Kind { RETRYABLE, OPERATIONAL, PERMANENT }

    /** Classified error; {@code code} is sanitized (without exception messages). */
    public record Classification(Kind kind, String code) {}

    public sealed interface Decision permits Retry, Fail {}

    public record Retry(Instant nextAttemptAt, Duration delay, String code) implements Decision {}

    public record Fail(String code) implements Decision {}

    public static final String PUBLISH_TIMEOUT = "PUBLISH_TIMEOUT";
    public static final String MAX_ATTEMPTS_EXCEEDED = "MAX_ATTEMPTS_EXCEEDED";

    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final int maxAttempts;
    private final DoubleSupplier random;

    @Autowired
    public OutboxRetryPolicy(OutboxPublisherProperties properties) {
        this(properties, () -> ThreadLocalRandom.current().nextDouble());
    }

    /** @param random values in {@code [0, 1)}; the tests fix it to get deterministic results */
    public OutboxRetryPolicy(OutboxPublisherProperties properties, DoubleSupplier random) {
        this.initialBackoff = properties.initialBackoff();
        this.maxBackoff = properties.maxBackoff();
        this.maxAttempts = properties.maxAttempts();
        this.random = Objects.requireNonNull(random, "random");
    }

    public boolean canRetry(int attempts) {
        return attempts < maxAttempts;
    }

    /** Decides what to do after attempt number {@code attempts} fails. */
    public Decision decide(int attempts, Classification error, Instant now) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(now, "now");
        if (error.kind() == Kind.PERMANENT) {
            return new Fail(error.code());
        }
        if (!canRetry(attempts)) {
            return new Fail(MAX_ATTEMPTS_EXCEEDED + " last=" + error.code());
        }
        Duration base = error.kind() == Kind.OPERATIONAL ? maxBackoff : backoff(attempts);
        Duration delay = jitter(base);
        return new Retry(now.plus(delay), delay, error.code());
    }

    /** Exponential backoff without jitter, bounded and without overflow. */
    public Duration backoff(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts debe ser al menos 1");
        }
        int exponent = attempts - 1;
        // 2^62 already exceeds any reasonable Duration: it is cut off before shifting.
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
    Duration jitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double r = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        long delay = half + Math.round((baseMillis - half) * r);
        return Duration.ofMillis(Math.clamp(delay, 1, baseMillis));
    }

    /** Classifies the real cause (it unwraps {@code ExecutionException}/{@code CompletionException}). */
    public Classification classify(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof java.util.concurrent.TimeoutException) {
            // Ambiguous: Kafka may have received the record anyway. Retrying may duplicate (same eventId).
            return new Classification(Kind.RETRYABLE, PUBLISH_TIMEOUT);
        }
        if (cause instanceof AuthenticationException) {
            return new Classification(Kind.OPERATIONAL, "KAFKA_AUTHENTICATION:" + name(cause));
        }
        if (cause instanceof AuthorizationException) {
            return new Classification(Kind.OPERATIONAL, "KAFKA_AUTHORIZATION:" + name(cause));
        }
        if (cause instanceof InvalidTopicException) {
            return new Classification(Kind.PERMANENT, "INVALID_TOPIC");
        }
        if (cause instanceof RecordTooLargeException || cause instanceof RecordBatchTooLargeException) {
            return new Classification(Kind.PERMANENT, "RECORD_TOO_LARGE");
        }
        if (cause instanceof SerializationException) {
            return new Classification(Kind.PERMANENT, "SERIALIZATION");
        }
        if (cause instanceof IllegalArgumentException) {
            return new Classification(Kind.PERMANENT, "INVALID_PAYLOAD");
        }
        if (cause instanceof RetriableException) {
            // It includes Kafka's TimeoutException (no metadata, delivery.timeout exhausted) and network errors.
            return new Classification(Kind.RETRYABLE, "KAFKA_RETRIABLE:" + name(cause));
        }
        if (cause instanceof KafkaException) {
            return new Classification(Kind.OPERATIONAL, "KAFKA_ERROR:" + name(cause));
        }
        return new Classification(Kind.RETRYABLE, "UNEXPECTED:" + name(cause));
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = Objects.requireNonNull(error, "error");
        while ((current instanceof ExecutionException || current instanceof CompletionException)
            && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** Simple name of the class: never the message, which may include data from the record or the configuration. */
    private static String name(Throwable error) {
        String simple = error.getClass().getSimpleName();
        return simple.isEmpty() ? "Anonymous" : simple;
    }
}
