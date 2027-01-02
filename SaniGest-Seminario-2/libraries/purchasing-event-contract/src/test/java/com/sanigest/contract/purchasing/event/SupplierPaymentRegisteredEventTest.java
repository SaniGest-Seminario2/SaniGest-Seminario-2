package com.sanigest.contract.purchasing.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SupplierPaymentRegisteredEventTest {

    private static SupplierPaymentRegisteredEvent event(UUID payment, String occurredAt) {
        return SupplierPaymentRegisteredEvent.of(Instant.parse(occurredAt), new SupplierPaymentRegisteredEvent.Data(
            payment, 7, "PAG-000001", UUID.randomUUID(), "CMP-000001", PurchaseRecordedEvent.Type.EXPENSE, "Luz",
            "ELECTRICITY", null, "Edesur", "2026-12-23", SupplierPaymentRegisteredEvent.Method.TRANSFER, "1180.00",
            "TRX-SECRETA", null, "Ana Pérez", Instant.parse("2026-12-23T10:00:00Z"),
            UUID.randomUUID(), null, "0.00", "0.00", "1180.00"));
    }

    @Test
    void samePaymentAlwaysProducesTheSameEventIdAndPartitionsByCompany() {
        UUID payment = UUID.randomUUID();
        var first = event(payment, "2026-12-23T10:00:00Z");
        assertEquals(first.eventId(), event(payment, "2026-12-23T11:00:00Z").eventId());
        assertNotEquals(first.eventId(), SupplierPaymentRegisteredEvent.eventIdFor(UUID.randomUUID()));
        assertEquals("7", first.partitionKey());
        assertEquals(payment.toString(), first.aggregateId());
    }

    @Test
    void toStringLeavesOutSensitiveData() {
        var event = event(UUID.randomUUID(), "2026-12-23T10:00:00Z");
        for (String text : new String[] {event.toString(), event.data().toString()}) {
            assertFalse(text.contains("TRX-SECRETA") || text.contains("Edesur") || text.contains("Ana"));
        }
    }

    private static SupplierPaymentRegisteredEvent.Data withoutMethod(UUID payment, UUID purchase) {
        return new SupplierPaymentRegisteredEvent.Data(payment, 7, "CMP-000001", purchase, "CMP-000001",
            PurchaseRecordedEvent.Type.EXPENSE, "Luz", "ELECTRICITY", null, "Edesur", "2026-12-23", null, "1180.00",
            null, null, null, Instant.parse("2026-12-23T10:00:00Z"), null, null, null, null, null);
    }

    @Test
    void onlyACashPurchaseMayLackMethodAndAuthor() {
        UUID id = UUID.randomUUID();
        var cash = SupplierPaymentRegisteredEvent.of(Instant.parse("2026-12-23T10:00:00Z"), withoutMethod(id, id));
        assertEquals(SupplierPaymentRegisteredEvent.CASH_PURCHASE_AGGREGATE_TYPE, cash.aggregateType());
        assertThrows(NullPointerException.class, () -> withoutMethod(id, UUID.randomUUID()));
    }

    /** With another event type: a consumer that does not know about notes does not count the refund as a payment. */
    @Test
    void theMoneyOfASupplierNoteTravelsWithItsOwnType() {
        UUID note = UUID.randomUUID();
        var event = SupplierPaymentRegisteredEvent.of(Instant.parse("2026-12-23T10:00:00Z"),
            new SupplierPaymentRegisteredEvent.Data(note, 7, "NPR-000001", UUID.randomUUID(), "CMP-000001",
                PurchaseRecordedEvent.Type.PURCHASE, "Papel", null, null, "Papelera", "2026-12-23",
                SupplierPaymentRegisteredEvent.Method.CASH, "118.00", null, "Dañada", "Ana Pérez",
                Instant.parse("2026-12-23T10:00:00Z"), UUID.randomUUID(),
                SupplierPaymentRegisteredEvent.NoteKind.CREDIT, "0.00", "0.00", "118.00"));
        assertEquals("purchasing.supplier-note.settled", event.eventType());
        assertEquals("SUPPLIER_NOTE", event.aggregateType());
        assertEquals(SupplierPaymentRegisteredEvent.EVENT_TYPE, event(note, "2026-12-23T10:00:00Z").eventType());
    }
}
