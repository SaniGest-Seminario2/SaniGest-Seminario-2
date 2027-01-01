package com.sanigest.notification.service;

import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.entity.InboxEvent;
import com.sanigest.notification.entity.RejectedKafkaMessage;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.exceptions.InboxErrors;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.exceptions.UnsupportedEventException;
import com.sanigest.notification.messaging.handler.IncomingEventHandler;
import com.sanigest.notification.repository.InboxEventRepository;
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

/**
 * Transactional processing of the Inbox. Each call is <b>one</b> PostgreSQL transaction that includes the Inbox
 * record, the notification and its payload: either everything is committed or nothing is. It does not publish
 * to Kafka, commit offsets or make external calls; the consumer commits the offset only after this method
 * returns (that is, after the commit).
 * <p>
 * Deduplication: {@code INSERT … ON CONFLICT (consumer_name, event_id) DO NOTHING}. If it was not inserted, the
 * event already existed and its fingerprint is compared: equal → DUPLICATE (without effects); different →
 * CONFLICT (quarantine, touching nothing). With two concurrent instances, the second INSERT waits for the first
 * one's commit and then sees the conflict, so only one creates the notification.
 */
@Service
public class InboxEventService {

    private static final Logger LOG = LoggerFactory.getLogger(InboxEventService.class);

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
            if (byKey.put(handlerKey(handler.eventType(), handler.eventVersion()), handler) != null) {
                throw new IllegalStateException("Duplicate handler for " + handler.eventType() + " v" + handler.eventVersion());
            }
        }
        this.handlers = Map.copyOf(byKey);
    }

    public boolean supports(String eventType, int eventVersion) {
        return handlers.containsKey(handlerKey(eventType, eventVersion));
    }

    /**
     * @throws UnsupportedEventException if there is no handler (permanent; nothing is recorded)
     * @throws RuntimeException          any persistence error: the whole transaction is rolled back
     */
    @Transactional
    public InboxProcessingResult process(ValidatedEvent event, KafkaRecordMetadata metadata) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(metadata, "metadata");
        IncomingEventHandler handler = handlers.get(handlerKey(event.eventType(), event.eventVersion()));
        if (handler == null) {
            throw new UnsupportedEventException(event.eventType(), event.eventVersion());
        }
        Instant now = now();
        InboxEvent row = InboxEvent.received(event, metadata, now);
        if (inbox.insertIfAbsent(row)) {
            handler.handle(event, now);
            if (!inbox.markProcessed(row.getId(), now)) {
                throw new IllegalStateException("The Inbox record was not in RECEIVED");
            }
            return InboxProcessingResult.PROCESSED;
        }
        return resolveExisting(event.eventId(), event.fingerprint(), metadata, now);
    }

    /**
     * Definitive rejection of an identifiable event: Inbox REJECTED + quarantine, in one transaction. If the event
     * was already recorded, it is not changed: same content → the previous result; other content → CONFLICT.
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
        return resolveExisting(event.eventId(), event.fingerprint(), metadata, now);
    }

    private InboxProcessingResult resolveExisting(java.util.UUID eventId, String fingerprint,
        KafkaRecordMetadata metadata,
                                           Instant now) {
        InboxEvent previous = inbox.findByConsumerNameAndEventId(metadata.consumerName(), eventId)
            .orElseThrow(() -> new IllegalStateException("Inbox conflict without a visible record"));
        if (!previous.getPayloadFingerprint().equals(fingerprint)) {
            rejected.insertIfAbsent(RejectedKafkaMessage.of(metadata, InboxErrors.EVENT_ID_CONFLICT, eventId, fingerprint, now));
            LOG.error("Inbox: eventId {} reused with different content on {}; the original record is kept "
                + "(status {}) and the message goes to quarantine", eventId, metadata.coordinates(), previous.getStatus());
            return InboxProcessingResult.CONFLICT;
        }
        return switch (previous.getStatus()) {
            case PROCESSED -> InboxProcessingResult.DUPLICATE;
            case REJECTED -> InboxProcessingResult.REJECTED;
            // RECEIVED only exists within an uncommitted transaction; seeing it indicates an inconsistent state.
            case RECEIVED -> throw new IllegalStateException("Inbox record in RECEIVED outside its transaction");
        };
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String handlerKey(String eventType, int eventVersion) {
        return eventType + "#" + eventVersion;
    }
}
