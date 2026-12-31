package com.sanigest.contract.billing.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class InvoiceIssuedEventTest {

    private static InvoiceIssuedEvent.Data data(UUID invoiceId) {
        return new InvoiceIssuedEvent.Data(invoiceId, 7, "FAC-000001", "B0100000001", "2026-12-23", null,
            InvoiceIssuedEvent.PaymentCondition.CASH, "100.00", "0.00", "18.00", "118.00", "Ana Pérez",
            "ana@example.com", "Ferretería Central", null, null, "131000009", null, null, null);
    }

    @Test
    void sameInvoiceAlwaysProducesTheSameEventId() {
        UUID invoice = UUID.randomUUID();
        var first = InvoiceIssuedEvent.of(Instant.parse("2026-12-23T10:00:00Z"), data(invoice));
        var retry = InvoiceIssuedEvent.of(Instant.parse("2026-12-23T11:00:00Z"), data(invoice));
        assertEquals(first.eventId(), retry.eventId());
        assertNotEquals(first.eventId(), InvoiceIssuedEvent.eventIdFor(UUID.randomUUID()));
        assertEquals(invoice.toString(), first.partitionKey());
        assertEquals(InvoiceIssuedEvent.AGGREGATE_TYPE, first.aggregateType());
    }

    @Test
    void toStringHidesPersonalData() {
        var event = InvoiceIssuedEvent.of(Instant.now(), data(UUID.randomUUID()));
        assertFalse(event.toString().contains("ana@example.com"));
        assertFalse(event.data().toString().contains("Ana"));
    }
}
