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
 * Clasifica errores de publicación y decide entre reintentar o pasar a FAILED.
 * <p>
 * Espera exponencial acotada: {@code base = min(maxBackoff, initialBackoff · 2^(attempts-1))}, con
 * <em>equal jitter</em>: el retardo final es uniforme en {@code [base/2, base]}, siempre positivo y nunca
 * mayor que {@code maxBackoff}. {@code attempts} es el número de reclamaciones del evento (incluida la actual).
 * <ul>
 *   <li>{@link Kind#RETRYABLE}: fallos transitorios (timeout, red, broker no disponible).</li>
 *   <li>{@link Kind#OPERATIONAL}: autenticación/autorización u otros errores de Kafka no transitorios.
 *       Requieren alerta; se reintentan con la espera máxima y siguen limitados por {@code max-attempts},
 *       para no gastar intentos rápidamente ni reintentar sin fin.</li>
 *   <li>{@link Kind#PERMANENT}: payload inválido, topic inválido, registro demasiado grande o serialización.
 *       Reintentar no cambia el resultado: FAILED inmediato.</li>
 * </ul>
 */
@Component
public class OutboxRetryPolicy {

    public enum Kind { RETRYABLE, OPERATIONAL, PERMANENT }

    /** Error clasificado; {@code code} está saneado (sin mensajes de excepción). */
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

    /** @param random valores en {@code [0, 1)}; las pruebas lo fijan para obtener resultados deterministas */
    public OutboxRetryPolicy(OutboxPublisherProperties properties, DoubleSupplier random) {
        this.initialBackoff = properties.initialBackoff();
        this.maxBackoff = properties.maxBackoff();
        this.maxAttempts = properties.maxAttempts();
        this.random = Objects.requireNonNull(random, "random");
    }

    public boolean canRetry(int attempts) {
        return attempts < maxAttempts;
    }

    /** Decide qué hacer tras un fallo del intento número {@code attempts}. */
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

    /** Espera exponencial sin jitter, acotada y sin desbordamiento. */
    public Duration backoff(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts debe ser al menos 1");
        }
        int exponent = attempts - 1;
        // 2^62 ya excede cualquier Duration razonable: se corta antes de desplazar.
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

    /** Uniforme en {@code [base/2, base]}, mínimo 1 ms. */
    Duration jitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double r = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        long delay = half + Math.round((baseMillis - half) * r);
        return Duration.ofMillis(Math.clamp(delay, 1, baseMillis));
    }

    /** Clasifica la causa real (desenvuelve {@code ExecutionException}/{@code CompletionException}). */
    public Classification classify(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof java.util.concurrent.TimeoutException) {
            // Ambiguo: Kafka pudo recibir el registro igualmente. Reintentar puede duplicar (mismo eventId).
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
            // Incluye el TimeoutException de Kafka (sin metadatos, delivery.timeout agotado) y errores de red.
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

    /** Nombre simple de la clase: nunca el mensaje, que puede incluir datos del registro o de configuración. */
    private static String name(Throwable error) {
        String simple = error.getClass().getSimpleName();
        return simple.isEmpty() ? "Anonymous" : simple;
    }
}
