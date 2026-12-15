package com.sanigest.notification.service;

import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.entity.RejectedKafkaMessage;
import com.sanigest.notification.repository.RejectedKafkaMessageRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.entity.InboxEvent;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.exceptions.UnsupportedEventException;
import com.sanigest.notification.repository.InboxEventRepository;
import com.sanigest.notification.handlers.IncomingEventHandler;

/**
 * Procesamiento transaccional del Inbox. Cada llamada es <b>una</b> transacción PostgreSQL que incluye el
 * registro Inbox, la notificación y su payload: o se confirma todo o nada. No publica en Kafka, no confirma
 * offsets y no hace llamadas externas; el consumidor confirma el offset solo después de que este método
 * devuelve (es decir, tras el commit).
 * <p>
 * Deduplicación: {@code INSERT … ON CONFLICT (consumer_name, event_id) DO NOTHING}. Si no se insertó, el evento
 * ya existía y se compara su fingerprint: igual → DUPLICATE (sin efectos); distinto → CONFLICT (cuarentena,
 * sin tocar nada). Con dos instancias concurrentes, el segundo INSERT espera al commit del primero y luego
 * ve el conflicto, así que solo una crea la notificación.
 */
@Service
public class InboxEventService {

    private static final Logger LOG = LoggerFactory.getLogger(InboxEventService.class);

    public static final String EVENT_ID_CONFLICT = "EVENT_ID_CONFLICT";

    private final InboxEventRepository inbox;
    private final RejectedKafkaMessageRepository rejected;
    private final Map<String, IncomingEventHandler> handlers;
    private final Clock clock;

    public InboxEventService(InboxEventRepository inbox, RejectedKafkaMessageRepository rejected,
                             List<IncomingEventHandler> handlers, Clock clock) {
        this.inbox = inbox;
        this.rejected = rejected;
        this.clock = clock;
        var byKey = new HashMap<String, IncomingEventHandler>();
        for (IncomingEventHandler handler : handlers) {
            if (byKey.put(key(handler.eventType(), handler.eventVersion()), handler) != null) {
                throw new IllegalStateException("Handler duplicado para " + handler.eventType() + " v" + handler.eventVersion());
            }
        }
        this.handlers = Map.copyOf(byKey);
    }

    public boolean supports(String eventType, int eventVersion) {
        return handlers.containsKey(key(eventType, eventVersion));
    }

    /**
     * @throws UnsupportedEventException si no hay handler (permanente; no se registra nada)
     * @throws RuntimeException          cualquier error de persistencia: la transacción se revierte entera
     */
    @Transactional
    public InboxProcessingResult process(ValidatedEvent event, KafkaRecordMetadata metadata) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(metadata, "metadata");
        IncomingEventHandler handler = handlers.get(key(event.eventType(), event.eventVersion()));
        if (handler == null) {
            throw new UnsupportedEventException(event.eventType(), event.eventVersion());
        }
        Instant now = now();
        InboxEvent row = InboxEvent.received(event, metadata, now);
        if (inbox.insertIfAbsent(row)) {
            handler.handle(event, now);
            if (!inbox.markProcessed(row.getId(), now)) {
                throw new IllegalStateException("El registro Inbox no estaba en RECEIVED");
            }
            return InboxProcessingResult.PROCESSED;
        }
        return existing(event.eventId(), event.fingerprint(), metadata, now);
    }

    /**
     * Rechazo definitivo de un evento identificable: Inbox REJECTED + cuarentena, en una transacción. Si el
     * evento ya estaba registrado, no se cambia: mismo contenido → el resultado previo; otro contenido → CONFLICT.
     */
    @Transactional
    public InboxProcessingResult reject(InvalidEventException.Identified event, String errorCode,
                                        KafkaRecordMetadata metadata) {
        Instant now = now();
        InboxEvent row = InboxEvent.rejected(event.eventId(), event.eventType(), event.eventVersion(),
            event.sourceService(), event.aggregateType(), event.aggregateId(), event.fingerprint(), event.occurredAt(),
            metadata, now, errorCode);
        if (inbox.insertIfAbsent(row)) {
            rejected.insertIfAbsent(RejectedKafkaMessage.of(metadata, errorCode, event.eventId(), event.fingerprint(), now));
            return InboxProcessingResult.REJECTED;
        }
        return existing(event.eventId(), event.fingerprint(), metadata, now);
    }

    private InboxProcessingResult existing(java.util.UUID eventId, String fingerprint, KafkaRecordMetadata metadata,
                                           Instant now) {
        InboxEvent previous = inbox.findByConsumerNameAndEventId(metadata.consumerName(), eventId)
            .orElseThrow(() -> new IllegalStateException("Conflicto de Inbox sin registro visible"));
        if (!previous.getPayloadFingerprint().equals(fingerprint)) {
            rejected.insertIfAbsent(RejectedKafkaMessage.of(metadata, EVENT_ID_CONFLICT, eventId, fingerprint, now));
            LOG.error("Inbox: eventId {} reutilizado con contenido distinto en {}; se conserva el registro original "
                + "(estado {}) y el mensaje queda en cuarentena", eventId, metadata.coordinates(), previous.getStatus());
            return InboxProcessingResult.CONFLICT;
        }
        return switch (previous.getStatus()) {
            case PROCESSED -> InboxProcessingResult.DUPLICATE;
            case REJECTED -> InboxProcessingResult.REJECTED;
            // RECEIVED solo existe dentro de una transacción no confirmada; verla indica un estado inconsistente.
            case RECEIVED -> throw new IllegalStateException("Registro Inbox en RECEIVED fuera de su transacción");
        };
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String key(String eventType, int eventVersion) {
        return eventType + "#" + eventVersion;
    }
}
