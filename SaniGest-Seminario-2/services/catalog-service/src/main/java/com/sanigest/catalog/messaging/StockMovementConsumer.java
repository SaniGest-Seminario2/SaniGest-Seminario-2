package com.sanigest.catalog.messaging;

import com.sanigest.catalog.service.StockMovementService;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumidor de {@code inventory.stock-movements.v1} sobre {@link MessagingService#subscribeRecords}. Devolver
 * normalmente confirma el offset; lanzar lo deja sin confirmar y la librería reintenta con backoff. Por eso:
 * <ul>
 *   <li>Evento válido → {@link StockMovementService#apply} (transacción confirmada, o duplicado) → devuelve.</li>
 *   <li>Mensaje inválido (permanente) → cuarentena en {@code rejected_stock_messages} → devuelve.</li>
 *   <li>Error transitorio (PostgreSQL caído, timeout…) → lanza: el registro se reintenta sin perderse.</li>
 * </ul>
 * Los logs llevan eventId, coordenadas y códigos; nunca el payload.
 */
public class StockMovementConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(StockMovementConsumer.class);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MessagingService messaging;
    private final StockMovementService service;
    private final String topic;
    private final ConsumerOptions options;
    private Subscription subscription;

    public StockMovementConsumer(MessagingService messaging, StockMovementService service, String topic,
                                 ConsumerOptions options) {
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.service = Objects.requireNonNull(service, "service");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
    }

    public void onRecord(IncomingRecord record) {
        String headerId = record.header(MessagingService.EVENT_ID_HEADER);
        StockMovementEvent event;
        try {
            event = parse(record.value(), headerId);
        } catch (InvalidMessage invalid) {
            quarantine(record, headerId, invalid.getMessage());
            return;
        }
        try {
            var result = service.apply(event);
            if (result == StockMovementService.Result.DUPLICATE) {
                log.info("Movimiento duplicado ignorado: eventId={} en {}", event.eventId(), coordinates(record));
            }
        } catch (DataIntegrityViolationException e) {
            // Restricción de la base incumplida de forma determinista: reintentar no la resolvería.
            quarantine(record, event.id(), "PERSISTENCE_REJECTED");
        } catch (RuntimeException e) {
            log.warn("Fallo transitorio aplicando eventId={} en {} ({}); offset no confirmado, se reintentará",
                event.eventId(), coordinates(record), e.getClass().getSimpleName());
            throw e;
        }
    }

    StockMovementEvent parse(String value, String headerId) {
        if (value == null) {
            throw new InvalidMessage("TOMBSTONE");
        }
        StockMovementEvent event;
        try {
            event = mapper.readValue(value, StockMovementEvent.class);
        } catch (JacksonException e) {
            // Incluye las validaciones del contrato (cantidades, líneas vacías, enums desconocidos).
            throw new InvalidMessage("INVALID_PAYLOAD");
        }
        if (!StockMovementEvent.EVENT_TYPE.equals(event.eventType())) {
            throw new InvalidMessage("UNSUPPORTED_EVENT_TYPE");
        }
        if (event.eventVersion() != StockMovementEvent.EVENT_VERSION) {
            throw new InvalidMessage("UNSUPPORTED_EVENT_VERSION");
        }
        if (headerId != null && !headerId.equals(event.id())) {
            throw new InvalidMessage("EVENT_ID_MISMATCH");
        }
        return event;
    }

    private void quarantine(IncomingRecord record, String eventId, String reason) {
        service.quarantine(record.topic(), record.partition(), record.offset(), eventId, reason);
        log.warn("Mensaje rechazado en {}: {} (eventId {}). Registrado en cuarentena", coordinates(record), reason,
            eventId);
    }

    private static String coordinates(IncomingRecord record) {
        return record.topic() + "-" + record.partition() + "@" + record.offset();
    }

    static final class InvalidMessage extends RuntimeException {
        InvalidMessage(String code) {
            super(code, null, false, false);
        }
    }

    @Override
    public synchronized void start() {
        if (subscription == null) {
            subscription = messaging.subscribeRecords(topic, options, this::onRecord);
            log.info("Consumidor de movimientos de stock suscrito a {}", topic);
        }
    }

    @Override
    public synchronized void stop() {
        if (subscription != null) {
            subscription.close();
            subscription = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return subscription != null;
    }
}
