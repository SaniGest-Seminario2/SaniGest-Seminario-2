package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;

import java.math.BigDecimal;

/** Lo que una nota de crédito acredita de una línea de la factura. */
@Embeddable
public class CreditNoteLine {

    /** Posición de la línea en la factura, desde 0. */
    @Column(name = "invoice_line", nullable = false)
    private int invoiceLine;

    @Embedded
    private InvoiceLine credited;

    protected CreditNoteLine() {}

    /**
     * @param before       cantidad ya acreditada por notas anteriores
     * @param withoutItbis la nota restituye solo el precio
     */
    public CreditNoteLine(int invoiceLine, InvoiceLine line, BigDecimal before, BigDecimal quantity,
            boolean withoutItbis) {
        this.invoiceLine = invoiceLine;
        this.credited = line.credit(before, quantity, withoutItbis);
    }

    public int getInvoiceLine() { return invoiceLine; }
    /** Los datos de la línea con la cantidad y los importes acreditados. */
    public InvoiceLine getCredited() { return credited; }
}
