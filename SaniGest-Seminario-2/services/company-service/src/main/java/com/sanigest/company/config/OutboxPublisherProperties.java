package com.sanigest.company.config;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración del publicador del outbox ({@code company.outbox.publisher.*}). Se valida al arrancar: una
 * configuración incoherente impide iniciar el servicio en lugar de publicar con garantías degradadas.
 *
 * @param enabled         activa el scheduler; con {@code false} los eventos quedan en PENDING (útil en pruebas)
 * @param pollInterval    espera entre el final de una ronda y el inicio de la siguiente (fixed delay)
 * @param batchSize       máximo de eventos reclamados por ronda; nunca supera la capacidad libre
 * @param maxConcurrency  publicaciones simultáneas por instancia (hilos del executor dedicado)
 * @param leaseDuration   validez de una reclamación; al vencer, otro worker puede recuperar el evento
 * @param publishTimeout  espera máxima de la confirmación de Kafka por evento
 * @param maxAttempts     reclamaciones máximas por evento antes de pasar a FAILED
 * @param initialBackoff  espera base del primer reintento
 * @param maxBackoff      espera máxima entre reintentos
 * @param shutdownTimeout espera máxima, al apagar, de las publicaciones en curso
 */
@ConfigurationProperties("company.outbox.publisher")
public record OutboxPublisherProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("50") int batchSize,
    @DefaultValue("5") int maxConcurrency,
    @DefaultValue("2m") Duration leaseDuration,
    @DefaultValue("15s") Duration publishTimeout,
    @DefaultValue("10") int maxAttempts,
    @DefaultValue("5s") Duration initialBackoff,
    @DefaultValue("30m") Duration maxBackoff,
    @DefaultValue("5s") Duration shutdownTimeout
) {

    public static final int MAX_BATCH_SIZE = 500;
    public static final int MAX_CONCURRENCY = 64;
    public static final int MAX_ATTEMPTS = 100;

    public OutboxPublisherProperties {
        positive(pollInterval, "poll-interval");
        positive(leaseDuration, "lease-duration");
        positive(publishTimeout, "publish-timeout");
        positive(initialBackoff, "initial-backoff");
        positive(maxBackoff, "max-backoff");
        positive(shutdownTimeout, "shutdown-timeout");
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw invalid("batch-size debe estar entre 1 y " + MAX_BATCH_SIZE);
        }
        if (maxConcurrency < 1 || maxConcurrency > MAX_CONCURRENCY) {
            throw invalid("max-concurrency debe estar entre 1 y " + MAX_CONCURRENCY);
        }
        if (maxAttempts < 1 || maxAttempts > MAX_ATTEMPTS) {
            throw invalid("max-attempts debe estar entre 1 y " + MAX_ATTEMPTS);
        }
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw invalid("max-backoff debe ser mayor o igual que initial-backoff");
        }
        // Se reclama como máximo la capacidad libre y cada evento empieza a publicarse de inmediato, así que el
        // lease solo debe cubrir una publicación más la actualización de estado: se exige el doble del timeout.
        if (leaseDuration.compareTo(publishTimeout.multipliedBy(2)) < 0) {
            throw invalid("lease-duration debe ser al menos el doble de publish-timeout");
        }
    }

    /** Eventos que pueden reclamarse ahora, dada la capacidad libre del executor. */
    public int claimLimit(int freeSlots) {
        return Math.max(0, Math.min(batchSize, freeSlots));
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw invalid(name + " debe ser positivo");
        }
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("company.outbox.publisher." + message);
    }
}
