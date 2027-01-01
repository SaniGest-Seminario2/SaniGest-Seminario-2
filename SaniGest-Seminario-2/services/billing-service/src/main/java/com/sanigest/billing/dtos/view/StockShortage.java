package com.sanigest.billing.dtos.view;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What an invoice cannot take out.
 *
 * @param lot     the one its lines chose, or the serial number; {@code null} if what falls short is the product
 * @param expired the lot can no longer be sold
 */
public record StockShortage(UUID productId, String lot, BigDecimal available, boolean expired) {

    public boolean concerns(InvoiceLineCommand line) {
        return productId.equals(line.productId()) && (lot == null || lot.equals(line.lot()) || ofSerial(line));
    }

    /** What falls short is a serial number of the line. */
    public boolean ofSerial(InvoiceLineCommand line) {
        return lot != null && line.serials().contains(lot);
    }
}
