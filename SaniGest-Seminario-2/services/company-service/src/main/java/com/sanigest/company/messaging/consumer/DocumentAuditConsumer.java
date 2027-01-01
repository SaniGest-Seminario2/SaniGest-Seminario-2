package com.sanigest.company.messaging.consumer;

import com.sanigest.company.service.AuditLogService;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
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
 * Consumer of {@code audit.events.v1}, with the same rules as Billing Service's: returning normally commits the offset; an
 * invalid message goes to quarantine ({@code rejected_audit_messages}) and a transient error is thrown so that the library
 * retries it. The logs carry eventId, coordinates and codes; never the payload.
 */
public class DocumentAuditConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DocumentAuditConsumer.class);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MessagingService messaging;
    private final AuditLogService service;
    private final String topic;
    private final ConsumerOptions options;
    private Subscription subscription;

    public DocumentAuditConsumer(MessagingService messaging, AuditLogService service, String topic, ConsumerOptions options) {
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.service = Objects.requireNonNull(service, "service");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
    }

    public void onRecord(IncomingRecord record) {
        String headerId = record.header(MessagingService.EVENT_ID_HEADER);
        DocumentAuditedEvent event;
        try {
            event = parse(record.value(), headerId);
        } catch (InvalidMessage invalid) {
            quarantineRecord(record, headerId, invalid.getMessage());
            return;
        }
        try {
            boolean recorded = service.record(event);
            log.info("Document audit {}: eventId={} on {}", recorded ? "recorded" : "duplicate, ignored", event.eventId(),
                coordinatesOf(record));
        } catch (DataIntegrityViolationException exception) {
            // Database constraint violated deterministically: retrying would not solve it.
            quarantineRecord(record, event.id(), "PERSISTENCE_REJECTED");
        } catch (RuntimeException exception) {
            log.warn("Transient failure recording eventId={} on {} ({}); offset not committed, it will be retried",
                event.eventId(), coordinatesOf(record), exception.getClass().getSimpleName());
            throw exception;
        }
    }

    private DocumentAuditedEvent parse(String value, String headerId) {
        if (value == null) throw new InvalidMessage("TOMBSTONE");
        DocumentAuditedEvent event;
        try {
            event = mapper.readValue(value, DocumentAuditedEvent.class);
        } catch (JacksonException exception) {
            throw new InvalidMessage("INVALID_PAYLOAD");
        }
        if (!DocumentAuditedEvent.EVENT_TYPE.equals(event.eventType())) throw new InvalidMessage("UNSUPPORTED_EVENT_TYPE");
        if (event.eventVersion() != DocumentAuditedEvent.EVENT_VERSION) {
            throw new InvalidMessage("UNSUPPORTED_EVENT_VERSION");
        }
        if (headerId != null && !headerId.equals(event.id())) throw new InvalidMessage("EVENT_ID_MISMATCH");
        return event;
    }

    private void quarantineRecord(IncomingRecord record, String eventId, String reason) {
        service.quarantineMessage(record.topic(), record.partition(), record.offset(), eventId, reason);
        log.warn("Message rejected on {}: {} (eventId {}). Recorded in quarantine", coordinatesOf(record), reason, eventId);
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
            log.info("Document audit consumer subscribed to {}", topic);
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
