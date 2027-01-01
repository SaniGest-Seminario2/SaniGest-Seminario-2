package com.sanigest.contract.billing.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SaleRecordedEventTest {

    private static SaleRecordedEvent.Line line() {
        return new SaleRecordedEvent.Line(UUID.randomUUID(), "Papel bond carta", SaleRecordedEvent.ItemType.PRODUCT,
            "2", "50.00", "100.00", "0.00", "18.00", "118.00", "18.00", false, null, null, null);
    }

    private static SaleRecordedEvent.Data data(UUID saleId, List<SaleRecordedEvent.Line> lines) {
        return new SaleRecordedEvent.Data(saleId, 7, "FAC-000001", "2026-12-23", null,
            SaleRecordedEvent.PaymentCondition.CASH, SaleRecordedEvent.ReceiptType.CONSUMIDOR_FINAL, UUID.randomUUID(),
            UUID.randomUUID(), "100.00", "0.00", "18.00", "118.00", lines,
            SaleRecordedEvent.PaymentMethod.CASH, UUID.randomUUID(), "0.00", "0.00", "0.00");
    }

    @Test
    void sameSaleAlwaysProducesTheSameEventIdAndPartitionsByCompany() {
        UUID sale = UUID.randomUUID();
        var first = SaleRecordedEvent.of(Instant.parse("2026-12-23T10:00:00Z"), data(sale, List.of(line())));
        var retry = SaleRecordedEvent.of(Instant.parse("2026-12-23T11:00:00Z"), data(sale, List.of(line())));
        assertEquals(first.eventId(), retry.eventId());
        assertNotEquals(first.eventId(), SaleRecordedEvent.eventIdFor(UUID.randomUUID()));
        assertNotEquals(first.eventId(), InvoiceIssuedEvent.eventIdFor(sale));
        assertEquals("7", first.partitionKey());
        assertEquals(sale.toString(), first.aggregateId());
    }

    @Test
    void linesAreRequiredAndCopied() {
        assertThrows(IllegalArgumentException.class, () -> data(UUID.randomUUID(), List.of()));
        var lines = new ArrayList<>(List.of(line()));
        var data = data(UUID.randomUUID(), lines);
        lines.add(line());
        assertEquals(1, data.lines().size());
    }
}
