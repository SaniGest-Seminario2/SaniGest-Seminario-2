package com.sanigest.contract.purchasing.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PurchaseRecordedEventTest {

    private static PurchaseRecordedEvent.Data expense(UUID purchaseId) {
        return new PurchaseRecordedEvent.Data(purchaseId, 7, "COM-000001", PurchaseRecordedEvent.Type.EXPENSE,
            "2026-12-23", null, PurchaseRecordedEvent.PaymentCondition.CASH, null, UUID.randomUUID(), "ELECTRICITY",
            null, UUID.randomUUID(), "1000.00", "0.00", "180.00", "1180.00", List.of(), "0.00",
            "180.00", "0.00", "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    void sameDocumentAlwaysProducesTheSameEventIdAndPartitionsByCompany() {
        UUID purchase = UUID.randomUUID();
        var first = PurchaseRecordedEvent.of(Instant.parse("2026-12-23T10:00:00Z"), expense(purchase));
        var retry = PurchaseRecordedEvent.of(Instant.parse("2026-12-23T11:00:00Z"), expense(purchase));
        assertEquals(first.eventId(), retry.eventId());
        assertNotEquals(first.eventId(), PurchaseRecordedEvent.eventIdFor(UUID.randomUUID()));
        assertEquals("7", first.partitionKey());
        assertEquals(purchase.toString(), first.aggregateId());
    }

    @Test
    void expensesHaveNoLines() {
        assertTrue(expense(UUID.randomUUID()).lines().isEmpty());
    }
}
