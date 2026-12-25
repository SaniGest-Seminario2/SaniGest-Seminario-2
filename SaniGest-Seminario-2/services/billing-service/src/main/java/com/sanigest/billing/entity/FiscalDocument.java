package com.sanigest.billing.entity;

import java.math.BigDecimal;
import java.util.UUID;

/** Comprobante fiscal que se envía a la DGII: una factura o una nota de crédito. */
public interface FiscalDocument {
    UUID getId();
    long getCompanyId();
    String getNcf();
    BigDecimal getTotal();
}
