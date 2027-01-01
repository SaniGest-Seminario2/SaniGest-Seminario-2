package com.sanigest.gateway.dtos.receivable;

import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * What can still be withheld on a payable. {@code isrConcept} is the one a payment already used (later ones cannot
 * use another); {@code supplierTaxId} guides the choice: 9 digits, company; 11, natural person.
 */
public record WithholdableBody(
    String isrBase,
    String itbisBase,
    @AllowedValues({"ISR_RENT", "ISR_FEES", "ISR_OTHER", "ISR_TECHNICAL"}) @Nullable String isrConcept,
    @Nullable String supplierTaxId
) {

    /** Without the RNC or the national ID: an accidental log must not record them. */
    @Override
    public String toString() {
        return "WithholdableBody[isrBase=" + isrBase + ", itbisBase=" + itbisBase + "]";
    }
}
