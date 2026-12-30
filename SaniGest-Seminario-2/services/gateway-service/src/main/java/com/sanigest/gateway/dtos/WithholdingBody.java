package com.sanigest.gateway.dtos;

/** What was withheld from a supplier in a payment. {@code isr} or {@code itbis} is {@code null} if that tax was not withheld. */
public record WithholdingBody(Tax isr, Tax itbis) {

    /** {@code rate} is the percentage that applied on the payment's date; {@code amount}, base times rate. */
    public record Tax(String concept, String rate, String base, String amount) {}
}
