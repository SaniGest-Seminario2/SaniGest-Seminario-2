package com.sanigest.billing.policy;

import static com.sanigest.billing.support.Invoices.ITEMS;
import static com.sanigest.billing.support.Invoices.PRODUCT;
import static com.sanigest.billing.support.Invoices.SERVICE;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.entity.embeddable.InvoiceLine;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ManualPricePolicyTest {

    private static InvoiceLineCommand line(UUID product, String price) {
        return new InvoiceLineCommand(product, BigDecimal.ONE, new BigDecimal(price), BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    private static InvoiceLineCommand manual(UUID product, String price) {
        return line(product, price).withManualPrice(new BigDecimal("1000.00"));
    }

    private static List<InvoiceLine> saved(InvoiceLineCommand line) {
        return List.of(InvoiceLine.of(line, ITEMS.get(line.productId())));
    }

    @Test
    void onlyAPriceTheDocumentDidNotHaveNeedsPermission() {
        assertFalse(ManualPricePolicy.setsPrices(List.of(line(PRODUCT, "900")), List.of()));
        assertTrue(ManualPricePolicy.setsPrices(List.of(line(SERVICE, "1"), manual(PRODUCT, "900")), List.of()));

        var manual = saved(manual(PRODUCT, "900.00"));
        assertFalse(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "900")), manual));
        assertTrue(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "800")), manual));
        assertTrue(ManualPricePolicy.setsPrices(List.of(manual(SERVICE, "900")), manual));
        // The same price for a box is another price.
        assertTrue(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "900").withUnit("BOX", BigDecimal.ONE)), manual));
        var box = saved(manual(PRODUCT, "900.00").withUnit("BOX", BigDecimal.TEN));
        assertFalse(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "900").withUnit("BOX", BigDecimal.ONE)), box));
        assertTrue(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "900")), box));
        // The saved price came from the catalog: nobody had set it.
        assertTrue(ManualPricePolicy.setsPrices(List.of(manual(PRODUCT, "900")), saved(line(PRODUCT, "900.00"))));
    }
}
