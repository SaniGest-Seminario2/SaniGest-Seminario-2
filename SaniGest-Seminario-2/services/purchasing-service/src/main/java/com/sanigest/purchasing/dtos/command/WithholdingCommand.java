package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.category.WithholdingConcept;

import java.math.BigDecimal;

/**
 * What is withheld in a payment: the concept and the base of each tax; the service calculates the amounts with the rate
 * in effect on the payment's date. {@link #NONE} if nothing is withheld.
 */
public record WithholdingCommand(WithholdingConcept isrConcept, BigDecimal isrBase, WithholdingConcept itbisConcept,
    BigDecimal itbisBase) {

    public static final WithholdingCommand NONE = new WithholdingCommand(null, null, null, null);

    public boolean isEmpty() {
        return equals(NONE);
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "WithholdingCommand[isr=" + isrConcept + ", itbis=" + itbisConcept + "]";
    }
}
