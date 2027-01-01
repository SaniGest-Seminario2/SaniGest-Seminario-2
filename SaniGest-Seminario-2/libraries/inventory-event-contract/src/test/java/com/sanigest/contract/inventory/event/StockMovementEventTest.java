package com.sanigest.contract.inventory.event;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Lot;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class StockMovementEventTest {

    private static final UUID DOC = UUID.fromString("0c7d8f8e-8b7b-4f57-9a43-1f1f6a0b2c3d");
    private static final UUID FIRST_PRODUCT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SECOND_PRODUCT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Test
    void groupsLinesOfTheSameProduct() {
        var event = StockMovementEvent.of(NOW, 7, new Source(SourceType.SALES_INVOICE, DOC, "FAC-1"), Direction.OUT,
            List.of(new Line(FIRST_PRODUCT, new BigDecimal("2")), new Line(SECOND_PRODUCT, BigDecimal.ONE),
                new Line(FIRST_PRODUCT, new BigDecimal("1.5"))));

        assertEquals(List.of(new Line(FIRST_PRODUCT, new BigDecimal("3.5")), new Line(SECOND_PRODUCT, BigDecimal.ONE)),
            event.lines());
        assertEquals(StockMovementEvent.EVENT_TYPE, event.eventType());
        assertEquals("7", event.partitionKey());
    }

    @Test
    void eventIdIsStablePerDocumentAndDifferentPerSource() {
        var invoice = new Source(SourceType.SALES_INVOICE, DOC, "FAC-1");
        assertEquals(StockMovementEvent.eventIdFor(invoice),
            StockMovementEvent.eventIdFor(new Source(SourceType.SALES_INVOICE, DOC, "otro número")));
        assertNotEquals(StockMovementEvent.eventIdFor(invoice),
            StockMovementEvent.eventIdFor(new Source(SourceType.PURCHASE, DOC, "FAC-1")));
        assertEquals(event(invoice).id(), StockMovementEvent.eventIdFor(invoice).toString());
    }

    @Test
    void eachPartOfADocumentHasItsOwnStableIdAndKeepsTheSource() {
        var purchase = new Source(SourceType.PURCHASE, DOC, "CMP-1");
        var lines = List.of(new Line(FIRST_PRODUCT, BigDecimal.ONE));
        var first = StockMovementEvent.ofPart(NOW, 7, purchase, FIRST_PRODUCT, "RCP-1", Direction.IN, lines);
        assertEquals(first, StockMovementEvent.ofPart(NOW, 7, purchase, FIRST_PRODUCT, "RCP-1", Direction.IN, lines));
        assertNotEquals(first.eventId(),
            StockMovementEvent.ofPart(NOW, 7, purchase, SECOND_PRODUCT, "RCP-2", Direction.IN, lines).eventId());
        assertNotEquals(first.eventId(), StockMovementEvent.eventIdFor(purchase));
        assertEquals(purchase, first.source());
        assertEquals(FIRST_PRODUCT, first.partId());
        assertEquals("RCP-1", first.partNumber());
        assertNull(StockMovementEvent.of(NOW, 7, purchase, Direction.IN, lines).partId());
    }

    @Test
    void rejectsInvalidQuantitiesAndEmptyMovements() {
        assertThrows(IllegalArgumentException.class, () -> new Line(FIRST_PRODUCT, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new Line(FIRST_PRODUCT, new BigDecimal("-1")));
        assertThrows(IllegalArgumentException.class, () -> new Line(FIRST_PRODUCT, new BigDecimal("0.00001")));
        assertDoesNotThrow(() -> new Line(FIRST_PRODUCT, new BigDecimal("1.50000")));
        var source = new Source(SourceType.PURCHASE, DOC, "C-1");
        assertThrows(IllegalArgumentException.class, () -> StockMovementEvent.of(NOW, 7, source, Direction.IN, List.of()));
        assertThrows(IllegalArgumentException.class, () -> StockMovementEvent.of(NOW, 0, source, Direction.IN,
            List.of(new Line(FIRST_PRODUCT, BigDecimal.ONE))));
    }

    private static StockMovementEvent event(Source source) {
        return StockMovementEvent.of(NOW, 7, source, Direction.OUT, List.of(new Line(FIRST_PRODUCT, BigDecimal.ONE)));
    }

    @Test
    void negativeStockIsOnlyAllowedIfItIsSaid() {
        var event = event(new Source(SourceType.SALES_INVOICE, DOC, "FAC-1"));
        assertFalse(event.allowNegative());
        assertTrue(event.allowingNegative(true).allowNegative());
        assertEquals(event, event.allowingNegative(true).allowingNegative(false));
        // An event from before the setting does not carry it.
        assertFalse(new StockMovementEvent(event.eventId(), event.eventType(), 1, NOW, 7, event.source(), event.direction(),
            event.lines(), null, null, null, null, null).allowNegative());
    }

    @Test
    void theDateAndTheSettingDoNotEraseEachOther() {
        var date = LocalDate.of(2026, 12, 20);
        var event = StockMovementEvent.ofPart(NOW, 7, new Source(SourceType.SALES_INVOICE, DOC, "FAC-1"), FIRST_PRODUCT,
            "NC-1",
            Direction.IN, List.of(new Line(FIRST_PRODUCT, BigDecimal.ONE))).soldTo(DOC).datedOn(date)
            .allowingNegative(true);
        assertEquals(DOC, event.customerId());
        assertEquals(date, event.documentDate());
        assertEquals("NC-1", event.partNumber());
        assertTrue(event.datedOn(date).allowNegative());
    }

    @Test
    void theCostOfARepeatedProductIsAddedUnlessAPartIsUnknown() {
        var source = new Source(SourceType.PURCHASE, DOC, "CMP-1");
        var known = new Line(FIRST_PRODUCT, BigDecimal.TWO, null, new BigDecimal("66.67"));
        var other = new Line(FIRST_PRODUCT, BigDecimal.ONE, null, new BigDecimal("33.33"));
        assertEquals(new BigDecimal("100.00"), StockMovementEvent.of(NOW, 7, source, Direction.IN, List.of(known, other))
            .lines().getFirst().cost());
        assertNull(StockMovementEvent.of(NOW, 7, source, Direction.IN,
            List.of(known, new Line(FIRST_PRODUCT, BigDecimal.ONE)))
            .lines().getFirst().cost());
        assertThrows(IllegalArgumentException.class,
            () -> new Line(FIRST_PRODUCT, BigDecimal.ONE, null, new BigDecimal("-0.01")));
        assertThrows(IllegalArgumentException.class,
            () -> new Line(FIRST_PRODUCT, BigDecimal.ONE, null, new BigDecimal("0.001")));
    }

    @Test
    void eachLineKeepsItsWarehouseAndAProductCannotHaveTwo() {
        UUID product = UUID.randomUUID(), warehouse = UUID.randomUUID();
        var source = new Source(SourceType.SALES_INVOICE, UUID.randomUUID(), "FAC-1");
        var event = StockMovementEvent.of(Instant.now(), 10, source, Direction.OUT,
            List.of(new Line(product, BigDecimal.ONE, warehouse), new Line(product, BigDecimal.TEN, warehouse)));
        assertEquals(List.of(new Line(product, new BigDecimal("11"), warehouse)), event.lines());
        assertThrows(IllegalArgumentException.class, () -> StockMovementEvent.of(Instant.now(), 10, source, Direction.OUT,
            List.of(new Line(product, BigDecimal.ONE, warehouse), new Line(product, BigDecimal.ONE))));
    }

    @Test
    void theLotsOfARepeatedProductAreJoined() {
        var may = LocalDate.of(2027, 5, 31);
        var source = new Source(SourceType.PURCHASE, DOC, "CMP-1");
        var line = StockMovementEvent.of(NOW, 7, source, Direction.IN,
            List.of(new Line(FIRST_PRODUCT, BigDecimal.TWO).ofLot("MAY", null),
            new Line(FIRST_PRODUCT, BigDecimal.ONE).ofLot("MAY", may),
            new Line(FIRST_PRODUCT, BigDecimal.ONE).ofLot("JUN", null),
            new Line(FIRST_PRODUCT, BigDecimal.ONE).ofLot(null, null))).lines().getFirst();
        assertEquals(new BigDecimal("5"), line.quantity());
        assertEquals(List.of(new Lot("MAY", may, new BigDecimal("3")), new Lot("JUN", null, BigDecimal.ONE)), line.lots());
    }

    @Test
    void aLotHasANameAndUnitsAndTheyDoNotExceedTheLine() {
        assertThrows(IllegalArgumentException.class, () -> new Lot(" ", null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new Lot("L".repeat(61), null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new Lot("L", null, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class,
            () -> new Line(FIRST_PRODUCT, BigDecimal.ONE, null, null, List.of(new Lot("L", null, BigDecimal.TWO))));
        // An event from before lots does not carry them.
        assertEquals(List.of(), new Line(FIRST_PRODUCT, BigDecimal.ONE, null, null, null).lots());
    }
}
