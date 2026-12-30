package com.sanigest.gateway.dtos;

/** Rate of a withholding concept from {@code validFrom}; it applies until the next one of the same concept. */
public record WithholdingRateBody(String concept, String validFrom, String rate) {}
