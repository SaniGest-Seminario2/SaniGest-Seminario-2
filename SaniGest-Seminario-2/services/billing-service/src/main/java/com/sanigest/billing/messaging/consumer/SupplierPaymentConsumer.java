package com.sanigest.billing.messaging.consumer;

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
 * Consumer of {@code purchasing.supplier-payments.v1}, with the same rules as Catalog Service's stock one: returning
 * normally commits the offset; an invalid message goes to quarantine ({@code rejected_movement_messages}) and a
 * transient error is thrown so that the library retries it. The logs carry eventId, coordinates and codes; never the
 * payload.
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
            quarantineRecord(record, headerId, invalid.getMessage());
            return;
        }
        try {
            boolean applied = service.apply(event);
            log.info("Supplier payment {}: eventId={} on {}", applied ? "recorded as an expense" : "duplicate, ignored",
                event.eventId(), coordinatesOf(record));
        } catch (DataIntegrityViolationException exception) {
            // Database constraint violated deterministically: retrying would not solve it.
            quarantineRecord(record, event.id(), "PERSISTENCE_REJECTED");
        } catch (DateTimeException | NumberFormatException exception) {
            quarantineRecord(record, event.id(), "INVALID_PAYLOAD");
        } catch (RuntimeException exception) {
            log.warn("Transient failure applying eventId={} on {} ({}); offset not committed, it will be retried",
                event.eventId(), coordinatesOf(record), exception.getClass().getSimpleName());
            throw exception;
        }
    }

    private SupplierPaymentRegisteredEvent parse(String value, String headerId) {
        if (value == null) throw new InvalidMessage("TOMBSTONE");
        SupplierPaymentRegisteredEvent event;
        try {
            event = mapper.readValue(value, SupplierPaymentRegisteredEvent.class);
        } catch (JacksonException exception) {
            throw new InvalidMessage("INVALID_PAYLOAD");
        }
        // A supplier note's money has its own type, and has to state its direction: in or out.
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

    private void quarantineRecord(IncomingRecord record, String eventId, String reason) {
        service.quarantineMessage(record.topic(), record.partition(), record.offset(), eventId, reason);
        log.warn("Message rejected on {}: {} (eventId {}). Recorded in quarantine", coordinatesOf(record), reason,
            eventId);
    }

    private static String coordinatesOf(IncomingRecord record) {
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
            log.info("Supplier payments consumer subscribed to {}", topic);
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
