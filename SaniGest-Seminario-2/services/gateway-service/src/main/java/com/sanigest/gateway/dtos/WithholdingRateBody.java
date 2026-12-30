package com.sanigest.gateway.dtos;

import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.gateway.openapi.Values;

/** Rate of a withholding concept from {@code validFrom}; it applies until the next one of the same concept. */
public record WithholdingRateBody(
    @Values(of = WithholdingConcept.class) String concept,
    String validFrom,
    String rate
) {}
