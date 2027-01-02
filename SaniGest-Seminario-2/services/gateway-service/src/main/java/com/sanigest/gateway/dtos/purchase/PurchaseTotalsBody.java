package com.sanigest.gateway.dtos.purchase;

/** Totals of the records that match the filter (not only the page; without drafts). */
public record PurchaseTotalsBody(
    String purchases,
    String expenses,
    String assets,
    String outstanding,
    String paid,
    String total
) {}
