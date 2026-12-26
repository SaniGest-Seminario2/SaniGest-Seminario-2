package com.sanigest.gateway.dtos;

/** Tasa de un concepto de retención desde {@code validFrom}; rige hasta la siguiente del mismo concepto. */
public record WithholdingRateBody(String concept, String validFrom, String rate) {}
