package com.sanigest.outbox.service;

import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.outbox.dtos.OutboxMessage;

import java.time.Clock;
import java.util.Objects;

/**
 * Records in the outbox what someone did to a business document, for the company's audit log. Call it within the transaction
 * that makes the change, like {@link OutboxWriter#append}: if the change is rolled back, so is its record.
 */
public class DocumentAuditWriter {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public DocumentAuditWriter(OutboxWriter outbox, Clock clock, String topic) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.topic = Objects.requireNonNull(topic, "topic");
    }

    /** Saving a document without changing anything is not recorded. */
    public void append(DocumentAuditedEvent.Data data) {
        if (data.action() == Action.UPDATED && data.changes().isEmpty()) return;
        var event = DocumentAuditedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), event.aggregateType(),
            event.aggregateId(), topic, event.partitionKey(), event));
    }
}
