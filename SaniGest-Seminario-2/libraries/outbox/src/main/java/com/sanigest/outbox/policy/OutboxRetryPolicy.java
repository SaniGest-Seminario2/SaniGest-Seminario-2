package com.sanigest.outbox.policy;

import com.sanigest.outbox.config.properties.OutboxProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.SerializationException;

/**
 * Decides between retrying and moving to FAILED after a publishing failure. Bounded exponential wait
 * ({@code min(maxBackoff, initialBackoff · 2^(attempts-1))}) with equal jitter: uniform in {@code [base/2, base]}.
 * <ul>
 *   <li>Permanent errors (invalid payload or topic, record too large) move to FAILED immediately.</li>
 *   <li>Operational errors (credentials, permissions or another non-transient Kafka error) need someone to fix the
 *       configuration: they always wait around {@code maxBackoff}, so as not to use up the attempts in minutes.</li>
 *   <li>The rest are transient and follow the exponential wait.</li>
 * </ul>
 */
public class OutboxRetryPolicy {

    public sealed interface Decision permits Retry, Fail {}
    public record Retry(Instant nextAttemptAt, String code, boolean operational) implements Decision {}
    public record Fail(String code) implements Decision {}

    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final int maxAttempts;
    private final DoubleSupplier random;

    public OutboxRetryPolicy(OutboxProperties properties) {
        this(properties, () -> ThreadLocalRandom.current().nextDouble());
    }

    OutboxRetryPolicy(OutboxProperties properties, DoubleSupplier random) {
        this.initialBackoff = properties.initialBackoff();
        this.maxBackoff = properties.maxBackoff();
        this.maxAttempts = properties.maxAttempts();
        this.random = Objects.requireNonNull(random, "random");
    }

    public Decision decide(int attempts, Throwable failure, Instant now) {
        Throwable cause = unwrap(failure);
        String code = errorCodeOf(cause);
        if (isPermanent(cause)) {
            return new Fail(code);
        }
        if (attempts >= maxAttempts) {
            return new Fail("MAX_ATTEMPTS_EXCEEDED last=" + code);
        }
        boolean operational = isOperational(cause);
        return new Retry(now.plus(withJitter(operational ? maxBackoff : backoffDelay(attempts))), code, operational);
    }

    Duration backoffDelay(int attempts) {
        int exponent = Math.max(0, attempts - 1);
        if (exponent >= 62) return maxBackoff;
        long factor = 1L << exponent;
        long initial = initialBackoff.toMillis();
        long max = maxBackoff.toMillis();
        return initial > max / factor ? maxBackoff : Duration.ofMillis(Math.min(max, initial * factor));
    }

    private Duration withJitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double factor = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        return Duration.ofMillis(Math.clamp(half + Math.round((baseMillis - half) * factor), 1, baseMillis));
    }

    private static boolean isPermanent(Throwable cause) {
        return cause instanceof IllegalArgumentException || cause instanceof InvalidTopicException
            || cause instanceof RecordTooLargeException || cause instanceof RecordBatchTooLargeException
            || cause instanceof SerializationException;
    }

    private static boolean isOperational(Throwable cause) {
        return cause instanceof KafkaException && !(cause instanceof RetriableException);
    }

    /** Only the class name: the message may include record or configuration data. */
    private static String errorCodeOf(Throwable cause) {
        if (cause instanceof java.util.concurrent.TimeoutException) return "PUBLISH_TIMEOUT";
        String name = cause.getClass().getSimpleName();
        return "KAFKA:" + (name.isEmpty() ? "Anonymous" : name);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = Objects.requireNonNull(error, "error");
        while ((current instanceof ExecutionException || current instanceof CompletionException)
            && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
