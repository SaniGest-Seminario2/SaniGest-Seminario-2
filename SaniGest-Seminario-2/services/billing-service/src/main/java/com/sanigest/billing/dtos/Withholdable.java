package com.sanigest.billing.dtos;

import java.math.BigDecimal;

/** Lo más que el cliente puede retener todavía de una factura: ISR sobre el importe sin ITBIS e ITBIS facturado. */
public record Withholdable(BigDecimal isr, BigDecimal itbis) {}
