package com.sanigest.messaging.kafka.contract;

import java.time.Duration;
import java.util.Objects;

/**
 * Opciones de una suscripción de {@link MessagingService#subscribeRecords}.
 *
 * @param pollTimeout          espera máxima de cada {@code poll}; también acota cuánto tarda en notarse el cierre
 * @param initialBackoff       primera espera tras un fallo de un registro
 * @param maxBackoff           espera máxima; debe ser menor que {@code max.poll.interval.ms}
 * @param maxImmediateAttempts fallos consecutivos del mismo registro antes de considerar la partición
 *                             suspendida (se registra con nivel SEVERE). No descarta el registro: se sigue
 *                             reintentando con {@code maxBackoff}.
 * @param closeTimeout         espera máxima para terminar el registro en curso y cerrar el consumidor
 */
public record ConsumerOptions(
    Duration pollTimeout,
    Duration initialBackoff,
    Duration maxBackoff,
    int maxImmediateAttempts,
    Duration closeTimeout
) {
    public ConsumerOptions {
        positive(pollTimeout, "pollTimeout");
        positive(initialBackoff, "initialBackoff");
        positive(maxBackoff, "maxBackoff");
        positive(closeTimeout, "closeTimeout");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("maxBackoff debe ser mayor o igual que initialBackoff");
        }
        if (maxImmediateAttempts < 1) {
            throw new IllegalArgumentException("maxImmediateAttempts debe ser mayor que cero");
        }
    }

    /** poll 500 ms, backoff 1 s a 30 s, 3 intentos inmediatos, cierre 10 s. */
    public static ConsumerOptions defaults() {
        return new ConsumerOptions(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(30), 3,
            Duration.ofSeconds(10));
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " debe ser positivo");
        }
    }
}
