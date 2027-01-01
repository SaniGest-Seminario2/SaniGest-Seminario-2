package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.gateway.openapi.AllowedValues;

/** Rate of a withholding concept from {@code validFrom}; it applies until the next one of the same concept. */
public record WithholdingRateBody(
    @AllowedValues(of = WithholdingConcept.class) String concept,
    String validFrom,
    String rate
) {}
