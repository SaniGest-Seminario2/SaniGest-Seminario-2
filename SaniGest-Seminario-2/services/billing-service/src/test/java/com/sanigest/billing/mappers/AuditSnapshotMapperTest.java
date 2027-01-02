package com.sanigest.billing.mappers;

import static com.sanigest.billing.support.Invoices.CUSTOMER;
import static com.sanigest.billing.support.Invoices.ISSUE_DATE;
import static com.sanigest.billing.support.Invoices.ITEMS;
import static com.sanigest.billing.support.Invoices.PRODUCT;
import static com.sanigest.billing.support.Invoices.SERVICE;
import static com.sanigest.billing.support.Invoices.WITH_TAX_ID;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.entity.Quote;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;
import com.sanigest.contract.audit.event.DocumentSnapshot;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** How the lines of a document are compared. */
class AuditSnapshotMapperTest {

    private static InvoiceLineCommand line(UUID product, String quantity, String discount, String itbis) {
        return new InvoiceLineCommand(product, new BigDecimal(quantity), new BigDecimal("100.00"), new BigDecimal(discount),
            itbis == null ? BigDecimal.ZERO : new BigDecimal(itbis), itbis == null);
    }

    private static DocumentSnapshot quoteOf(InvoiceLineCommand... lines) {
        return AuditSnapshotMapper.of(Quote.create(new QuoteCommand(10, CUSTOMER, ISSUE_DATE, null, List.of(lines)), "COT-1",
            ISSUE_DATE, WITH_TAX_ID, ITEMS, UUID.randomUUID(), UUID.randomUUID()));
    }

    private static List<Change> lineChanges(DocumentSnapshot before, DocumentSnapshot after) {
        return before.changesTo(after).stream().filter(change -> change.field().startsWith("lines.")).toList();
    }

    @Test
    void removingTheFirstLineDoesNotTouchTheOthers() {
        var removed = line(PRODUCT, "2", "0", "18");
        var kept = line(SERVICE, "1", "0", null);
        assertEquals(List.of(new Change("lines." + PRODUCT, "Resma papel carta | 2 x 100.00 | +18%", null)),
            lineChanges(quoteOf(removed, kept), quoteOf(kept)));
    }

    @Test
    void theSecondLineOfAProductIsAnotherField() {
        var first = line(PRODUCT, "2", "0", null);
        assertEquals(List.of(new Change("lines." + PRODUCT + ".2", "Resma papel carta | 1 x 100.00",
                "Resma papel carta | 1.5 x 100.00 | -10%")),
            lineChanges(quoteOf(first, line(PRODUCT, "1", "0", null)), quoteOf(first, line(PRODUCT, "1.50", "10", null))));
    }

    @Test
    void aPriceSetByHandSaysTheOneItReplaces() {
        var line = line(PRODUCT, "2", "0", null);
        assertEquals(List.of(new Change("lines." + PRODUCT, "Resma papel carta | 2 x 100.00", "Resma papel carta | 2 x 100.00 | =120.00")),
            lineChanges(quoteOf(line), quoteOf(line.withManualPrice(new BigDecimal("120.00")))));
    }

    @Test
    void theSameQuantityWithOtherDecimalsIsNotAChange() {
        assertEquals(List.of(), quoteOf(line(PRODUCT, "2", "0", "18")).changesTo(quoteOf(line(PRODUCT, "2.0000", "0.00",
            "18.00"))));
    }
}
