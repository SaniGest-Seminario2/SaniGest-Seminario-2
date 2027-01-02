package com.sanigest.purchasing.repository.custom;

import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.dtos.summary.PurchaseTotals;

/** Fragment with the aggregation of the list's totals (a single query grouped by type). */
public interface PurchaseTotalsRepository {

    /** Totals of the <b>registered documents</b> that match {@code query}; drafts never count. */
    PurchaseTotals calculateTotals(PurchaseQuery query);
}
