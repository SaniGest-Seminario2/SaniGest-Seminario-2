package com.sanigest.contract.billing.event;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class MoneyMovementEventTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Test
    void aMovementAndItsVoidingHaveTheirOwnStableIdsInTheSamePartition() {
        UUID movement = UUID.randomUUID();
        var recorded = MoneyMovementEvent.recorded(NOW, data(movement));
        var voided = MoneyMovementEvent.voided(NOW, data(movement));
        assertEquals(recorded.eventId(), MoneyMovementEvent.recorded(NOW.plusSeconds(60), data(movement)).eventId());
        assertEquals(voided.eventId(), MoneyMovementEvent.voided(NOW.plusSeconds(60), data(movement)).eventId());
        assertNotEquals(recorded.eventId(), voided.eventId());
        assertEquals("billing.money-movement.recorded", recorded.eventType());
        assertEquals("billing.money-movement.voided", voided.eventType());
        assertEquals("7", recorded.partitionKey());
        assertEquals(recorded.partitionKey(), voided.partitionKey());
        assertEquals(movement.toString(), voided.aggregateId());
    }

    private static MoneyMovementEvent.Data data(UUID movementId) {
        return new MoneyMovementEvent.Data(movementId, 7, "MOV-000001", MoneyMovementEvent.Type.EXPENSE, "TAX_PAYMENT",
            "2026-12-23", "118.00", UUID.randomUUID(), null, SaleRecordedEvent.PaymentMethod.CASH, UUID.randomUUID(),
            MoneyMovementEvent.TaxType.ITBIS);
    }
}
