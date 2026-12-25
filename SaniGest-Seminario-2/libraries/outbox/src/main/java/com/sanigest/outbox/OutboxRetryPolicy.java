package com.sanigest.outbox;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;

/**
 * Decide entre reintentar o pasar a FAILED tras un fallo de publicación. Espera exponencial acotada
 * ({@code min(maxBackoff, initialBackoff · 2^(attempts-1))}) con equal jitter: uniforme en {@code [base/2, base]}.
 * Los errores permanentes (payload o topic inválido, registro demasiado grande) pasan a FAILED de inmediato.
 */
public class OutboxRetryPolicy {

    public sealed interface Decision permits Retry, Fail {}
    public record Retry(Instant nextAttemptAt, String code) implements Decision {}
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
        String code = code(cause);
        if (isPermanent(cause)) {
            return new Fail(code);
        }
        if (attempts >= maxAttempts) {
            return new Fail("MAX_ATTEMPTS_EXCEEDED last=" + code);
        }
        return new Retry(now.plus(jitter(backoff(attempts))), code);
    }

    Duration backoff(int attempts) {
        int exponent = Math.max(0, attempts - 1);
        if (exponent >= 62) return maxBackoff;
        long factor = 1L << exponent;
        long initial = initialBackoff.toMillis();
        long max = maxBackoff.toMillis();
        return initial > max / factor ? maxBackoff : Duration.ofMillis(Math.min(max, initial * factor));
    }

    private Duration jitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double r = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        return Duration.ofMillis(Math.clamp(half + Math.round((baseMillis - half) * r), 1, baseMillis));
    }

    private static boolean isPermanent(Throwable cause) {
        return cause instanceof IllegalArgumentException || cause instanceof InvalidTopicException
            || cause instanceof RecordTooLargeException || cause instanceof RecordBatchTooLargeException
            || cause instanceof SerializationException;
    }

    /** Solo el nombre de la clase: el mensaje puede incluir datos del registro o de configuración. */
    private static String code(Throwable cause) {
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
