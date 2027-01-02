package com.sanigest.contract.billing.event;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CustomerPaymentRegisteredEventTest {

    @Test
    void sameCollectionAlwaysProducesTheSameEventIdAndPartitionsByCompany() {
        UUID payment = UUID.randomUUID();
        var first = CustomerPaymentRegisteredEvent.of(Instant.parse("2026-12-23T10:00:00Z"), data(payment));
        var retry = CustomerPaymentRegisteredEvent.of(Instant.parse("2026-12-23T11:00:00Z"), data(payment));
        assertEquals(first.eventId(), retry.eventId());
        assertNotEquals(first.eventId(), CustomerPaymentRegisteredEvent.eventIdFor(UUID.randomUUID()));
        assertEquals("7", first.partitionKey());
        assertEquals(payment.toString(), first.aggregateId());
    }

    private static CustomerPaymentRegisteredEvent.Data data(UUID paymentId) {
        return new CustomerPaymentRegisteredEvent.Data(paymentId, 7, "REC-000001", UUID.randomUUID(), "FAC-000001",
            UUID.randomUUID(), "2026-12-23", "118.00", "0.00", "18.00", "100.00", SaleRecordedEvent.PaymentMethod.CASH,
            UUID.randomUUID(), UUID.randomUUID());
    }
}
