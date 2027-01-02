package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/** What was withheld from a supplier in a payment. {@code isr} or {@code itbis} is {@code null} if that tax was not withheld. */
public record WithholdingBody(@Nullable Tax isr, @Nullable Tax itbis) {

    /** {@code rate} is the percentage that applied on the payment's date; {@code amount}, base times rate. */
    public record Tax(@AllowedValues(of = WithholdingConcept.class) String concept, String rate, String base,
        String amount) {}
}
