package com.sanigest.billing.dtos.summary;

import java.math.BigDecimal;

/**
 * Sums of the <b>issued</b> invoices that match the filter (not just the page; never drafts): invoiced,
 * collected ({@code facturado − pendiente}), outstanding and count.
 */
public record InvoiceTotals(BigDecimal invoiced, BigDecimal collected, BigDecimal outstanding, long count) {}
