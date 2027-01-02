package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.entity.embeddable.InvoiceLine;

import java.util.List;

/** When a document needs somebody who can set prices by hand. */
public final class ManualPricePolicy {

    private ManualPricePolicy() {}

    /**
     * Whoever cannot set prices can still edit and issue a document with the ones somebody else set.
     *
     * @param saved lines of the document being edited; empty in a new one
     * @return some line has a price set by hand that the saved document did not have
     */
    public static boolean setsPrices(List<InvoiceLineCommand> lines, List<InvoiceLine> saved) {
        return lines.stream().filter(InvoiceLineCommand::manualPrice)
            .anyMatch(line -> saved.stream().noneMatch(previous -> previous.hasManualPrice(line.productId(), line.unit(), line.unitPrice())));
    }
}
