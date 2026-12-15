package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.InboxProcessingResult;

/**
 * Métricas del Inbox y del consumidor. Etiquetas de baja cardinalidad: {@code result}, {@code reason} (prefijo del
 * código de error, antes de ':') y {@code exception} (nombre simple de la clase). Nunca eventId, notificationId,
 * invitationId, companyId ni correos.
 */
@Component
public class InboxMetrics {

    private final MeterRegistry registry;
    private final Counter received;
    private final Counter processed;
    private final Counter duplicate;
    private final Counter conflict;
    private final Counter notificationCreated;
    private final Counter notificationExpired;

    public InboxMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.received = Counter.builder("sanigest.inbox.events.received").description("Registros recibidos").register(registry);
        this.processed = Counter.builder("sanigest.inbox.events.processed").description("Eventos nuevos procesados").register(registry);
        this.duplicate = Counter.builder("sanigest.inbox.events.duplicate").description("Duplicados sin efectos").register(registry);
        this.conflict = Counter.builder("sanigest.inbox.events.conflict").description("Mismo eventId con otro contenido").register(registry);
        this.notificationCreated = Counter.builder("sanigest.notification.created").description("Notificaciones PENDING creadas").register(registry);
        this.notificationExpired = Counter.builder("sanigest.notification.expired").description("Notificaciones registradas ya vencidas").register(registry);
    }

    public void received() { received.increment(); }
    public void notificationCreated() { notificationCreated.increment(); }
    public void notificationExpired() { notificationExpired.increment(); }

    public void result(InboxProcessingResult result, Duration duration) {
        switch (result) {
            case PROCESSED -> processed.increment();
            case DUPLICATE -> duplicate.increment();
            case CONFLICT -> conflict.increment();
            case REJECTED -> { }
        }
        Timer.builder("sanigest.inbox.processing.duration").tag("result", result.name()).register(registry).record(duration);
    }

    public void rejected(String errorCode) {
        Counter.builder("sanigest.inbox.events.rejected").description("Mensajes en cuarentena")
            .tag("reason", reason(errorCode)).register(registry).increment();
    }

    /** Fallo transitorio: no se confirma el offset y el registro se reintentará. */
    public void failure(Throwable error) {
        Counter.builder("sanigest.inbox.processing.failure").description("Fallos de procesamiento reintentables")
            .tag("exception", error.getClass().getSimpleName()).register(registry).increment();
    }

    public static String reason(String code) {
        int colon = code.indexOf(':');
        return colon < 0 ? code : code.substring(0, colon);
    }
}
