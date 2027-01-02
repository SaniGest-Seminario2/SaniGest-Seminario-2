package com.sanigest.contract.audit.event;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class DocumentAuditedEventTest {

    private static final Instant NOW = Instant.parse("2027-01-02T10:00:00.123456789Z");

    @Test
    void twoEditsOfADocumentAreTwoEventsOfTheSamePartition() {
        var first = DocumentAuditedEvent.of(NOW, data(List.of()));
        var second = DocumentAuditedEvent.of(NOW, data(List.of()));
        assertNotEquals(first.eventId(), second.eventId());
        assertEquals("7", first.partitionKey());
        assertEquals("SALES_INVOICE", first.aggregateType());
        // What PostgreSQL keeps.
        assertEquals(Instant.parse("2027-01-02T10:00:00.123456Z"), first.occurredAt());
    }

    @Test
    void whatDoesNotFitIsCountedAndLongTextsAreCut() {
        var changes = IntStream.range(0, 53).mapToObj(index -> new Change("field" + index, null, "x")).toList();
        var data = data(changes);
        assertEquals(50, data.changes().size());
        assertEquals(3, data.omittedChanges());

        var change = new Change("notes", "a".repeat(500), "b".repeat(501));
        assertEquals("a".repeat(500), change.before());
        assertEquals("b".repeat(499) + "…", change.after());

        // A customer is called by its name, which can be longer than the number of a document.
        assertEquals("c".repeat(59) + "…", new Data(7, null, Action.CREATED, DocumentType.CUSTOMER, "1", "c".repeat(200), null,
            List.of()).documentNumber());
    }

    @Test
    void theLogsDoNotTellTheValues() {
        var event = DocumentAuditedEvent.of(NOW, data(List.of(new Change("total", "50000.00", "45000.00"))));
        assertFalse(event.toString().contains("45000"));
        assertFalse(event.toString().contains("Error de precio"));
        assertFalse(event.data().changes().toString().contains("45000"));
    }

    private static Data data(List<Change> changes) {
        return new Data(7, UUID.randomUUID(), Action.UPDATED, DocumentType.SALES_INVOICE, UUID.randomUUID().toString(), null,
            "Error de precio", changes);
    }
}
