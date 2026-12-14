package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * Métricas del Delivery Worker. Etiquetas acotadas: {@code reason} (código de error sin detalle tras {@code :}),
 * {@code outcome} y {@code source}. Nunca correo, notificationId, eventId, invitationId, claimId, Message-ID ni empresa.
 * <ul>
 *   <li>{@code sanigest.notification.delivery.claimed} y {@code .lease.expired{outcome}}</li>
 *   <li>{@code sanigest.notification.delivery.sent}: aceptadas por el servidor SMTP (en desarrollo, Mailpit). No es
 *       entrega en un buzón real.</li>
 *   <li>{@code .retry{reason}}, {@code .failed{reason}}, {@code .expired{source}}, {@code .unknown{reason}}</li>
 *   <li>{@code .stale}: resultados descartados porque la reclamación ya no era la vigente</li>
 *   <li>{@code .duration{outcome}}</li>
 *   <li>{@code sanigest.notification.payload.cleanup}: payloads cuyo material cifrado se eliminó</li>
 * </ul>
 * Capacidad ({@code .in_flight}, {@code .capacity}) se publica como gauge desde el worker, sin consultas a PostgreSQL.
 */
@Component
public class NotificationDeliveryMetrics {

    public static final String PREFIX = "sanigest.notification.delivery.";

    private final MeterRegistry registry;
    private final Counter claimed;
    private final Counter sent;
    private final Counter stale;
    private final Counter cleanup;

    public NotificationDeliveryMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.claimed = Counter.builder(PREFIX + "claimed").description("Notificaciones reclamadas para entrega")
            .register(registry);
        this.sent = Counter.builder(PREFIX + "sent")
            .description("Notificaciones aceptadas por el servidor SMTP (en CAPTURE: capturadas por Mailpit)")
            .register(registry);
        this.stale = Counter.builder(PREFIX + "stale")
            .description("Resultados descartados porque la reclamación ya no era la vigente").register(registry);
        this.cleanup = Counter.builder("sanigest.notification.payload.cleanup")
            .description("Payloads cuyo material cifrado se eliminó").register(registry);
    }

    public MeterRegistry registry() {
        return registry;
    }

    public void claimed(int count) {
        claimed.increment(count);
    }

    /** Reclamaciones abandonadas resueltas: {@code RECLAIMED}, {@code UNKNOWN}, {@code REQUEUED}, {@code EXPIRED}, {@code FAILED}. */
    public void leaseExpired(String outcome, int count) {
        if (count > 0) {
            registry.counter(PREFIX + "lease.expired", "outcome", outcome).increment(count);
        }
    }

    public void sent() {
        sent.increment();
    }

    public void retried(String code) {
        registry.counter(PREFIX + "retry", "reason", tag(code)).increment();
    }

    public void failed(String code) {
        registry.counter(PREFIX + "failed", "reason", tag(code)).increment();
    }

    /** {@code source}: {@code WORKER} (antes de enviar) o {@code RECOVERY} (barrido de vencidas). */
    public void expired(String source, int count) {
        if (count > 0) {
            registry.counter(PREFIX + "expired", "source", source).increment(count);
        }
    }

    public void unknown(String code) {
        registry.counter(PREFIX + "unknown", "reason", tag(code)).increment();
    }

    public void stale() {
        stale.increment();
    }

    public void payloadCleanup(int count) {
        cleanup.increment(count);
    }

    public void duration(String outcome, Duration duration) {
        Timer.builder(PREFIX + "duration").description("Duración del procesamiento de una notificación reclamada")
            .tag("outcome", outcome).register(registry).record(duration);
    }

    /** Solo el código, sin el detalle tras ':' (motivo de descifrado o clase), para acotar la cardinalidad. */
    public static String tag(String code) {
        int separator = code.indexOf(':');
        return separator < 0 ? code : code.substring(0, separator);
    }
}
