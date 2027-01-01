package com.sanigest.notification.messaging.consumer;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.exceptions.InboxErrors;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.exceptions.UnsupportedEventException;
import com.sanigest.notification.messaging.validation.IncomingEventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.RejectedMessageService;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Consumer of a notifications topic on top of {@link MessagingService#subscribeRecords}: the invitations one
 * ({@code company.invitation.delivery.v1}, {@link #CONSUMER_NAME}), the issued invoices one
 * ({@code billing.invoice-notifications.v1}, {@link #INVOICE_CONSUMER_NAME}), the subscription notices one
 * ({@code company.subscription-notifications.v1}, {@link #SUBSCRIPTION_CONSUMER_NAME}) and the payment reminders one
 * ({@code billing.collection-reminders.v1}, {@link #REMINDER_CONSUMER_NAME}). Each with its own validator and its own
 * consumer name in the Inbox.
 * <p>
 * {@link #onRecord} runs on kafka-messaging's consumer thread, sequentially per partition.
 * If it returns normally, the library commits {@code offset + 1}; if it throws, it does not commit, pauses the
 * partition and retries with backoff. That is why:
 * <ul>
 *   <li>Valid event → {@link InboxEventService#process} (committed transaction) → it returns.</li>
 *   <li>Invalid message (permanent) → durable quarantine (Inbox REJECTED if it is identifiable) → it returns.</li>
 *   <li>Transient error (PostgreSQL down, timeout, deadlock…) or failure writing the quarantine → it throws: the
 *       offset does not advance and the record is retried without being discarded.</li>
 * </ul>
 * The logs contain only eventId, topic, partition, offset, result and codes; never the payload, the email or the
 * encrypted material.
 */
public class CompanyInvitationKafkaConsumer implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(CompanyInvitationKafkaConsumer.class);

    /** Stable logical consumer of the Inbox. Do not change: it is part of the deduplication key. */
    public static final String CONSUMER_NAME = "notification-service:company-invitation-delivery";
    /** Logical consumer of issued invoices. Do not change: it is part of the deduplication key. */
    public static final String INVOICE_CONSUMER_NAME = "notification-service:invoice-issued";
    /** Logical consumer of subscription notices. Do not change: it is part of the deduplication key. */
    public static final String SUBSCRIPTION_CONSUMER_NAME = "notification-service:subscription-notice";

    /** Logical consumer of payment reminders. Do not change: it is part of the deduplication key. */
    public static final String REMINDER_CONSUMER_NAME = "notification-service:collection-reminder";

    static final String PERSISTENCE_REJECTED = "PERSISTENCE_REJECTED";
    static final String NO_HANDLER = "NO_HANDLER";

    private final MessagingService messaging;
    private final String consumerName;
    private final IncomingEventValidator validator;
    private final InboxEventService inbox;
    private final RejectedMessageService quarantine;
    private final InboxMetrics metrics;
    private final String topic;
    private final ConsumerOptions options;
    private final Clock clock;
    private Subscription subscription;

    public CompanyInvitationKafkaConsumer(MessagingService messaging, IncomingEventValidator validator,
                                          InboxEventService inbox, RejectedMessageService quarantine,
                                          InboxMetrics metrics, String topic, ConsumerOptions options, Clock clock) {
        this(CONSUMER_NAME, CompanyInvitationCreatedEvent.EVENT_TYPE, CompanyInvitationCreatedEvent.EVENT_VERSION,
            messaging, validator, inbox, quarantine, metrics, topic, options, clock);
    }

    /**
     * @param requiredEventType    type that must have a handler on startup
     * @param requiredEventVersion its version
     */
    public CompanyInvitationKafkaConsumer(String consumerName, String requiredEventType, int requiredEventVersion,
                                          MessagingService messaging, IncomingEventValidator validator,
                                          InboxEventService inbox, RejectedMessageService quarantine,
                                          InboxMetrics metrics, String topic, ConsumerOptions options, Clock clock) {
        this.consumerName = Objects.requireNonNull(consumerName, "consumerName");
        this.messaging = Objects.requireNonNull(messaging, "messaging");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.quarantine = Objects.requireNonNull(quarantine, "quarantine");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (!inbox.supports(requiredEventType, requiredEventVersion)) {
            throw new IllegalStateException("No handler registered for " + requiredEventType + ".v"
                + requiredEventVersion);
        }
    }

    /**
     * Processes a record. Returning normally means "durably resolved" (processed, duplicate or in quarantine):
     * only then is the offset committed.
     */
    public void onRecord(IncomingRecord record) {
        long start = System.nanoTime();
        metrics.recordReceived();
        var metadata = toMetadata(record);
        ValidatedEvent event;
        try {
            event = validator.validate(record.value(), record.header(MessagingService.EVENT_ID_HEADER));
        } catch (InvalidEventException invalid) {
            rejectInvalid(invalid, metadata, start);
            return;
        }
        InboxProcessingResult result;
        try {
            result = inbox.process(event, metadata);
        } catch (UnsupportedEventException exception) {
            recordQuarantine(metadata, NO_HANDLER, event, start);
            return;
        } catch (DataIntegrityViolationException exception) {
            // Database constraint violated deterministically: retrying would not solve it.
            recordQuarantine(metadata, PERSISTENCE_REJECTED, event, start);
            return;
        } catch (RuntimeException exception) {
            metrics.recordFailure(exception);
            LOG.warn("Transient failure processing eventId {} on {}: {}. Offset not committed; it will be retried",
                event.eventId(), metadata.coordinates(), exception.getClass().getSimpleName());
            throw exception;
        }
        metrics.recordResult(result, elapsedSince(start));
        switch (result) {
            case PROCESSED -> LOG.info("Event {} v{} processed: eventId {} on {}", event.eventType(),
                event.eventVersion(), event.eventId(), metadata.coordinates());
            case DUPLICATE -> LOG.info("Duplicate event ignored: eventId {} on {}", event.eventId(), metadata.coordinates());
            case REJECTED -> LOG.warn("Previously rejected event: eventId {} on {}", event.eventId(), metadata.coordinates());
            case CONFLICT -> metrics.recordRejected(InboxErrors.EVENT_ID_CONFLICT);
        }
    }

    private void rejectInvalid(InvalidEventException invalid, KafkaRecordMetadata metadata, long start) {
        try {
            if (invalid.identified() != null) {
                InboxProcessingResult result = inbox.reject(invalid.identified(), invalid.code(), metadata);
                metrics.recordResult(result, elapsedSince(start));
            } else {
                quarantine.quarantineMessage(metadata, invalid.code(), invalid.eventId(), null);
            }
        } catch (RuntimeException exception) {
            metrics.recordFailure(exception);
            LOG.warn("Could not record in quarantine the message from {} ({}): {}. Offset not committed",
                metadata.coordinates(), invalid.code(), exception.getClass().getSimpleName());
            throw exception;
        }
        metrics.recordRejected(invalid.code());
        LOG.warn("Message rejected on {}: {} (eventId {}). Recorded in quarantine", metadata.coordinates(),
            invalid.code(), invalid.eventId());
    }

    private void recordQuarantine(KafkaRecordMetadata metadata, String code, ValidatedEvent event, long start) {
        try {
            quarantine.quarantineMessage(metadata, code, event.eventId(), event.fingerprint());
        } catch (RuntimeException exception) {
            metrics.recordFailure(exception);
            throw exception;
        }
        metrics.recordRejected(code);
        metrics.recordResult(InboxProcessingResult.REJECTED, elapsedSince(start));
        LOG.error("Event {} on {} permanently rejected ({}). Recorded in quarantine", event.eventId(),
            metadata.coordinates(), code);
    }

    private KafkaRecordMetadata toMetadata(IncomingRecord record) {
        String value = record.value();
        return new KafkaRecordMetadata(consumerName, record.topic(), record.partition(), record.offset(),
            record.timestamp(), clock.instant(), value == null ? null : EventFingerprint.sha256Hex(value),
            value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length);
    }

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    @Override
    public synchronized void start() {
        if (subscription == null) {
            subscription = messaging.subscribeRecords(topic, options, this::onRecord);
            LOG.info("Consumer {} subscribed to {}", consumerName, topic);
        }
    }

    /** Stops receiving, waits (bounded) for the record in progress and closes the consumer. It commits nothing pending. */
    @Override
    public synchronized void stop() {
        if (subscription != null) {
            subscription.close();
            subscription = null;
            LOG.info("Consumer {} stopped", consumerName);
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return subscription != null;
    }
}
