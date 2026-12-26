package com.sanigest.billing.messaging;

import com.sanigest.billing.service.SupplierPaymentMovementService;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;

import java.time.DateTimeException;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumidor de {@code purchasing.supplier-payments.v1}, con las mismas reglas que el de existencias de Catalog Service:
 * devolver normalmente confirma el offset; un mensaje inválido va a cuarentena ({@code rejected_movement_messages}) y
 * un error transitorio se lanza para que la librería lo reintente. Los logs llevan eventId, coordenadas y códigos;
 * nunca el payload.
 */
public class SupplierPaymentConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SupplierPaymentConsumer.class);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MessagingService messaging;
    private final SupplierPaymentMovementService service;
    private final String topic;
    private final ConsumerOptions options;
    private Subscription subscription;

    public SupplierPaymentConsumer(MessagingService messaging, SupplierPaymentMovementService service, String topic,
            ConsumerOptions options) {
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.service = Objects.requireNonNull(service, "service");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
    }

    public void onRecord(IncomingRecord record) {
        String headerId = record.header(MessagingService.EVENT_ID_HEADER);
        SupplierPaymentRegisteredEvent event;
        try {
            event = parse(record.value(), headerId);
        } catch (InvalidMessage invalid) {
            quarantine(record, headerId, invalid.getMessage());
            return;
        }
        try {
            boolean applied = service.apply(event);
            log.info("Pago a proveedor {}: eventId={} en {}", applied ? "registrado como egreso" : "duplicado, ignorado",
                event.eventId(), coordinates(record));
        } catch (DataIntegrityViolationException e) {
            // Restricción de la base incumplida de forma determinista: reintentar no la resolvería.
            quarantine(record, event.id(), "PERSISTENCE_REJECTED");
        } catch (DateTimeException | NumberFormatException e) {
            quarantine(record, event.id(), "INVALID_PAYLOAD");
        } catch (RuntimeException e) {
            log.warn("Fallo transitorio aplicando eventId={} en {} ({}); offset no confirmado, se reintentará",
                event.eventId(), coordinates(record), e.getClass().getSimpleName());
            throw e;
        }
    }

    private SupplierPaymentRegisteredEvent parse(String value, String headerId) {
        if (value == null) throw new InvalidMessage("TOMBSTONE");
        SupplierPaymentRegisteredEvent event;
        try {
            event = mapper.readValue(value, SupplierPaymentRegisteredEvent.class);
        } catch (JacksonException e) {
            throw new InvalidMessage("INVALID_PAYLOAD");
        }
        // El dinero de una nota de proveedor lleva su propio tipo, y tiene que decir su sentido: entra o sale.
        String expected = event.data().noteKind() == null ? SupplierPaymentRegisteredEvent.EVENT_TYPE
            : SupplierPaymentRegisteredEvent.NOTE_EVENT_TYPE;
        if (!expected.equals(event.eventType())) {
            throw new InvalidMessage("UNSUPPORTED_EVENT_TYPE");
        }
        if (event.eventVersion() != SupplierPaymentRegisteredEvent.EVENT_VERSION) {
            throw new InvalidMessage("UNSUPPORTED_EVENT_VERSION");
        }
        if (headerId != null && !headerId.equals(event.id())) throw new InvalidMessage("EVENT_ID_MISMATCH");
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

    private static final class InvalidMessage extends RuntimeException {
        InvalidMessage(String code) {
            super(code, null, false, false);
        }
    }

    @Override
    public synchronized void start() {
        if (subscription == null) {
            subscription = messaging.subscribeRecords(topic, options, this::onRecord);
            log.info("Consumidor de pagos a proveedores suscrito a {}", topic);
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
