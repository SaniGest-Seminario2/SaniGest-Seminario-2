package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.enums.category.WithholdingConcept;

import java.math.BigDecimal;

/**
 * What can still be withheld on a record.
 *
 * @param isrBase       services without ITBIS, with their notes, on which ISR has not been withheld yet
 * @param itbisBase     ITBIS invoiced, with its notes, on which nothing has been withheld yet
 * @param isrConcept the one an earlier payment already used ({@code null} if none): the 606 accepts one per
 * document
 * @param supplierTaxId the supplier's document (9 digits, company; 11, natural person) or {@code null}
 */
public record Withholdable(BigDecimal isrBase, BigDecimal itbisBase, WithholdingConcept isrConcept,
    String supplierTaxId) {

    /** Without amounts or document. */
    @Override
    public String toString() {
        return "Withholdable[isrConcept=" + isrConcept + "]";
    }
}
