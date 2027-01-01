package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.InvoiceTotals;

/** Fragment with the aggregation of the list's totals (a single query). */
public interface InvoiceTotalsRepository {

    /** Totals of the <b>issued</b> invoices that match {@code query}; drafts never count. */
    InvoiceTotals calculateTotals(InvoiceQuery query);
}
