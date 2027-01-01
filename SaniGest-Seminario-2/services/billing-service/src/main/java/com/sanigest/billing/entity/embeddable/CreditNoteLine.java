package com.sanigest.billing.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;

import java.math.BigDecimal;
import java.util.List;

/** What a credit note credits of an invoice line. */
@Embeddable
public class CreditNoteLine {

    /** Position of the line on the invoice, from 0. */
    @Column(name = "invoice_line", nullable = false)
    private int invoiceLine;

    @Embedded
    private InvoiceLine credited;

    protected CreditNoteLine() {}

    /**
     * @param before       quantity already credited by earlier notes
     * @param serials      one for each unit credited, if the line has them
     * @param withoutItbis the note only returns the price
     */
    public CreditNoteLine(int invoiceLine, InvoiceLine line, BigDecimal before, BigDecimal quantity,
            List<String> serials, boolean withoutItbis) {
        this.invoiceLine = invoiceLine;
        this.credited = line.credit(before, quantity, serials, withoutItbis);
    }

    public int getInvoiceLine() { return invoiceLine; }
    /** The line's data with the credited quantity and amounts. */
    public InvoiceLine getCredited() { return credited; }
}
