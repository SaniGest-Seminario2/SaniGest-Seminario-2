package com.sanigest.billing.entity;

import java.math.BigDecimal;
import java.util.UUID;

/** Fiscal receipt sent to the DGII: an invoice or a credit note. */
public interface FiscalDocument {
    UUID getId();
    long getCompanyId();
    String getNcf();
    BigDecimal getTotal();
}
