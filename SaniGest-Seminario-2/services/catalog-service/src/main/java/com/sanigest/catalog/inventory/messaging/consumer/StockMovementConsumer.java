package com.sanigest.catalog.inventory.messaging.consumer;

import com.sanigest.catalog.inventory.service.StockMovementService;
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
 * Consumer of {@code inventory.stock-movements.v1} on {@link MessagingService#subscribeRecords}. Returning
 * normally commits the offset; throwing leaves it uncommitted and the library retries with backoff. That is why:
 * <ul>
 *   <li>Valid event → {@link StockMovementService#apply} (transaction committed, or duplicate) → returns.</li>
 *   <li>Invalid message (permanent) → quarantine in {@code rejected_stock_messages} → returns.</li>
 *   <li>Transient error (PostgreSQL down, timeout…) → throws: the record is retried without being lost.</li>
 * </ul>
 * The logs carry eventId, coordinates and codes; never the payload.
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
            quarantineRecord(record, headerId, invalid.getMessage());
            return;
        }
        try {
            var result = service.apply(event);
            if (result == StockMovementService.Result.DUPLICATE) {
                log.info("Duplicate movement ignored: eventId={} on {}", event.eventId(), coordinatesOf(record));
            }
        } catch (DataIntegrityViolationException exception) {
            // Database constraint violated deterministically: retrying would not solve it.
            quarantineRecord(record, event.id(), "PERSISTENCE_REJECTED");
        } catch (RuntimeException exception) {
            log.warn("Transient failure applying eventId={} on {} ({}); offset not committed, it will be retried",
                event.eventId(), coordinatesOf(record), exception.getClass().getSimpleName());
            throw exception;
        }
    }

    StockMovementEvent parse(String value, String headerId) {
        if (value == null) {
            throw new InvalidMessage("TOMBSTONE");
        }
        StockMovementEvent event;
        try {
            event = mapper.readValue(value, StockMovementEvent.class);
        } catch (JacksonException exception) {
            // It includes the contract's validations (quantities, empty lines, unknown enums).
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

    private void quarantineRecord(IncomingRecord record, String eventId, String reason) {
        service.quarantineMessage(record.topic(), record.partition(), record.offset(), eventId, reason);
        log.warn("Message rejected on {}: {} (eventId {}). Recorded in quarantine", coordinatesOf(record), reason,
            eventId);
    }

    private static String coordinatesOf(IncomingRecord record) {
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
            log.info("Stock movements consumer subscribed to {}", topic);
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
