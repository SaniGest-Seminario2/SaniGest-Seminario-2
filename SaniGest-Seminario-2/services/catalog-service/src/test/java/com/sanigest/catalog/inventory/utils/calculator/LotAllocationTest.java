package com.sanigest.catalog.inventory.utils.calculator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.LotStock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class LotAllocationTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 2, 10);
    private static final LotStock EXPIRED = lot("OLD", "2027-02-09", "4", "0");
    private static final LotStock MARCH = lot("MAR", "2027-03-31", "5", "2");
    private static final LotStock MAY = lot("MAY", "2027-05-31", "10", "0");
    private static final LotStock UNDATED = lot("", null, "3", "0");
    private static final List<LotStock> STOCK = List.of(EXPIRED, MARCH, MAY, UNDATED);

    @Test
    void whatExpiresFirstGoesOutFirst() {
        assertEquals("MAR 3, MAY 1", text(LotAllocation.allocateSellable(dec("4"), List.of(), STOCK, TODAY)));
        assertEquals("MAR 3, MAY 10,  3", text(LotAllocation.allocateSellable(dec("50"), List.of(), STOCK, TODAY)));
        assertEquals("16", LotAllocation.availableQuantity(STOCK, TODAY).toPlainString());
    }

    @Test
    void itCanBeSoldOnTheDayItExpires() {
        assertEquals("OLD 4", text(LotAllocation.allocateSellable(dec("4"), List.of(), STOCK,
            LocalDate.of(2027, 2, 9))));
        assertEquals("MAR 3", text(LotAllocation.allocateSellable(dec("3"), List.of(), STOCK, TODAY)));
    }

    /** The document already exists: first what can be sold, then the expired, and at the end what others set aside. */
    @Test
    void whatAlreadyWentOutAlwaysFindsItsLots() {
        assertEquals("MAR 3, MAY 10,  3, OLD 1",
            text(LotAllocation.allocateOutgoing(dec("17"), List.of(), STOCK, TODAY)));
        assertEquals("MAR 5, MAY 10,  3, OLD 4",
            text(LotAllocation.allocateOutgoing(dec("22"), List.of(), STOCK, TODAY)));
        assertThrows(IllegalStateException.class,
            () -> LotAllocation.allocateOutgoing(dec("23"), List.of(), STOCK, TODAY));
    }

    @Test
    void theChosenLotsGoFirstAsFarAsTheyReach() {
        assertEquals("MAR 5", text(LotAllocation.allocateOutgoing(dec("5"), wanted("MAR", "5"), STOCK, TODAY)));
        assertEquals("OLD 4, MAR 2", text(LotAllocation.allocateOutgoing(dec("6"), wanted("OLD", "9"), STOCK, TODAY)));
        assertEquals("MAR 3", text(LotAllocation.allocateOutgoing(dec("3"), wanted("GONE", "3"), STOCK, TODAY)));
    }

    /** Only what can be sold of the chosen ones; the rest, what expires first. */
    @Test
    void theChosenLotsAreSoldFirst() {
        assertEquals("MAY 2, MAR 3", text(LotAllocation.allocateSellable(dec("5"), wanted("MAY", "2"), STOCK, TODAY)));
        assertEquals("MAR 3, MAY 1", text(LotAllocation.allocateSellable(dec("4"), wanted("MAR", "4"), STOCK, TODAY)));
        assertEquals("MAR 1", text(LotAllocation.allocateSellable(dec("1"), wanted("OLD", "1"), STOCK, TODAY)));
    }

    @Test
    void whatEntersBeyondTheWantedLotsHasNone() {
        assertEquals("MAR 2,  1", text(LotAllocation.allocateIncoming(dec("3"), wanted("MAR", "2"))));
        assertEquals("MAR 1", text(LotAllocation.allocateIncoming(dec("1"), wanted("MAR", "2"))));
        assertEquals(" 3", text(LotAllocation.allocateIncoming(dec("3"), List.of())));
    }

    private static List<LotQuantity> wanted(String lot, String quantity) {
        return List.of(new LotQuantity(lot, dec(quantity)));
    }

    private static LotStock lot(String lot, String expiresOn, String onHand, String reserved) {
        return new LotStock(lot, expiresOn == null ? null : LocalDate.parse(expiresOn), dec(onHand), dec(reserved));
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    private static String text(List<LotQuantity> lots) {
        return lots.stream().map(lotQuantity -> lotQuantity.lot() + " " + lotQuantity.quantity().toPlainString())
            .collect(Collectors.joining(", "));
    }
}
