package com.sanigest.notification.config;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Delivery Worker ({@code notification.delivery.*}). Se valida al arrancar: una configuración incoherente impide iniciar
 * el servicio en lugar de entregar con garantías degradadas. La compatibilidad del lease con los timeouts SMTP
 * ({@code spring.mail.properties.mail.smtp.*}) la comprueba {@code NotificationDeliveryConfiguration}.
 *
 * @param enabled                {@code false} por defecto: sin worker ni scheduler hasta habilitarlo explícitamente
 *                               (compose.yml lo habilita en desarrollo). Kafka e Inbox funcionan igual.
 * @param pollInterval           espera entre el final de una ronda y el inicio de la siguiente (fixed delay)
 * @param batchSize              máximo de notificaciones reclamadas por ronda; nunca supera la capacidad libre
 * @param maxConcurrency         entregas simultáneas por instancia (hilos del executor y conexiones SMTP)
 * @param leaseDuration          validez de una reclamación; al vencer se recupera según haya empezado o no el envío
 * @param maxAttempts            reclamaciones máximas por notificación antes de FAILED
 * @param initialBackoff         espera base del primer reintento
 * @param maxBackoff             espera máxima entre reintentos
 * @param retryAmbiguousDelivery {@code false}: un resultado SMTP ambiguo queda DELIVERY_UNKNOWN (prioriza no duplicar,
 *                               a costa de que el correo pueda no haber llegado). {@code true} lo reintenta (puede
 *                               duplicar el correo de invitación).
 * @param shutdownTimeout        espera máxima, al apagar, de las entregas en curso
 * @param cleanupEnabled         limpieza periódica del material cifrado retirado (independiente del worker)
 * @param cleanupInterval        espera entre rondas de limpieza
 * @param cleanupBatchSize       payloads limpiados como máximo por ronda
 */
@ConfigurationProperties("notification.delivery")
public record NotificationDeliveryProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("20") int batchSize,
    @DefaultValue("3") int maxConcurrency,
    @DefaultValue("2m") Duration leaseDuration,
    @DefaultValue("5") int maxAttempts,
    @DefaultValue("5s") Duration initialBackoff,
    @DefaultValue("5m") Duration maxBackoff,
    @DefaultValue("false") boolean retryAmbiguousDelivery,
    @DefaultValue("15s") Duration shutdownTimeout,
    @DefaultValue("true") boolean cleanupEnabled,
    @DefaultValue("5m") Duration cleanupInterval,
    @DefaultValue("100") int cleanupBatchSize
) {

    public static final int MAX_BATCH_SIZE = 200;
    /** Conexiones SMTP y transacciones simultáneas por instancia: también acota el pool de PostgreSQL usado. */
    public static final int MAX_CONCURRENCY = 16;
    public static final int MAX_ATTEMPTS = 20;
    public static final int MAX_CLEANUP_BATCH_SIZE = 1000;
    /** Margen mínimo del lease: el envío SMTP más lento posible cabe dos veces. */
    public static final int LEASE_SAFETY_FACTOR = 2;

    public NotificationDeliveryProperties {
        positive(pollInterval, "poll-interval");
        positive(leaseDuration, "lease-duration");
        positive(initialBackoff, "initial-backoff");
        positive(maxBackoff, "max-backoff");
        positive(shutdownTimeout, "shutdown-timeout");
        positive(cleanupInterval, "cleanup-interval");
        range(batchSize, 1, MAX_BATCH_SIZE, "batch-size");
        range(maxConcurrency, 1, MAX_CONCURRENCY, "max-concurrency");
        range(maxAttempts, 1, MAX_ATTEMPTS, "max-attempts");
        range(cleanupBatchSize, 1, MAX_CLEANUP_BATCH_SIZE, "cleanup-batch-size");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw invalid("max-backoff debe ser mayor o igual que initial-backoff");
        }
        // Al apagar, las entregas en curso deben poder terminar antes de que venza su lease.
        if (shutdownTimeout.compareTo(leaseDuration) >= 0) {
            throw invalid("shutdown-timeout debe ser menor que lease-duration");
        }
    }

    /**
     * Notificaciones que pueden reclamarse ahora: nunca más que los huecos libres del executor, para que cada una empiece
     * a procesarse de inmediato y no venza su lease esperando turno.
     */
    public int claimLimit(int freeSlots) {
        return Math.max(0, Math.min(batchSize, freeSlots));
    }

    /**
     * Comprueba que el lease cubre {@value #LEASE_SAFETY_FACTOR} veces el peor caso de un envío SMTP (conexión + lectura
     * + escritura). El lease no sustituye a esos timeouts: solo debe ser mayor que ellos.
     */
    public void requireLeaseCovers(Duration smtpWorstCase) {
        Objects.requireNonNull(smtpWorstCase, "smtpWorstCase");
        if (leaseDuration.compareTo(smtpWorstCase.multipliedBy(LEASE_SAFETY_FACTOR)) < 0) {
            throw invalid("lease-duration debe ser al menos " + LEASE_SAFETY_FACTOR
                + " veces la suma de los timeouts SMTP (" + smtpWorstCase + ")");
        }
    }

    private static void positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw invalid(name + " debe ser positivo");
        }
    }

    private static void range(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw invalid(name + " debe estar entre " + min + " y " + max);
        }
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("notification.delivery." + message);
    }
}
