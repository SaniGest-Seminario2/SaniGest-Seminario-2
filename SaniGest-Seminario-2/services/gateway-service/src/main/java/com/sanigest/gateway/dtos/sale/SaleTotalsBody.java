package com.sanigest.gateway.dtos.sale;

/** Totals of all the sales in the filter (not only the page). See docs/sale-api.md. */
public record SaleTotalsBody(
    String total,
    String cash,
    String credit,
    long count,
    String averageTicket,
    String outstanding
) {}
