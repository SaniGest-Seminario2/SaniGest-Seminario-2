package com.sanigest.billing.dtos.view;

import java.math.BigDecimal;

/** The most the customer can still withhold on an invoice: ISR on the amount without ITBIS, and ITBIS invoiced. */
public record Withholdable(BigDecimal isr, BigDecimal itbis) {}
