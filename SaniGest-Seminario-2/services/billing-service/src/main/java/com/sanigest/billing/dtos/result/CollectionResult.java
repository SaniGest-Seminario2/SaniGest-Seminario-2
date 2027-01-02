package com.sanigest.billing.dtos.result;

import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;

/** The register collection, the invoice after applying it and the shift with its new totals. */
public record CollectionResult(CashCollection collection, Invoice invoice, CashSession session) {}
