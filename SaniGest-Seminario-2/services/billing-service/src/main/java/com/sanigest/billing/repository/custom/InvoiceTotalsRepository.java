package com.sanigest.billing.repository.custom;

import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.summary.InvoiceTotals;

/** Fragment with the aggregation of the list's totals (a single query). */
public interface InvoiceTotalsRepository {

    /** Totals of the <b>issued</b> invoices that match {@code query}; drafts never count. */
    InvoiceTotals calculateTotals(InvoiceQuery query);
}
