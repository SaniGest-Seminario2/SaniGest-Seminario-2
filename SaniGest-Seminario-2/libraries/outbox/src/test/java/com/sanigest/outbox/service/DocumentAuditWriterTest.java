package com.sanigest.outbox.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.outbox.dtos.OutboxMessage;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DocumentAuditWriterTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final DocumentAuditWriter writer = new DocumentAuditWriter(outbox, Clock.fixed(NOW, ZoneOffset.UTC), "audit.test");

    private static Data data(Action action, Change... changes) {
        return new Data(7, UUID.randomUUID(), action, DocumentType.PRODUCT, "p-1", null, null, List.of(changes));
    }

    @Test
    void recordsTheEventInTheOrderOfItsCompany() {
        var data = data(Action.UPDATED, new Change("price", "10.00", "12.00"));
        writer.append(data);

        var saved = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).append(saved.capture());
        var message = saved.getValue();
        assertEquals("audit.test", message.topic());
        assertEquals("7", message.partitionKey());
        assertEquals("PRODUCT", message.aggregateType());
        assertEquals("p-1", message.aggregateId());
        var event = (DocumentAuditedEvent) message.payload();
        assertEquals(NOW, event.occurredAt());
        assertSame(data, event.data());
    }

    @Test
    void savingWithoutChangesIsNotRecorded() {
        writer.append(data(Action.UPDATED));
        verify(outbox, never()).append(any());
    }

    @Test
    void anActionThatSaysItAllIsRecordedWithoutChanges() {
        writer.append(data(Action.VOIDED));
        verify(outbox).append(any());
    }
}
