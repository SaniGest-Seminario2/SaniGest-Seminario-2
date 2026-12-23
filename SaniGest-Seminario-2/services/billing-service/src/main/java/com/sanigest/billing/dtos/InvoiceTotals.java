package com.sanigest.billing.dtos;

import java.math.BigDecimal;

/**
 * Sumas de las facturas <b>emitidas</b> que cumplen el filtro (no solo la página; nunca borradores): facturado,
 * cobrado ({@code facturado − pendiente}), pendiente y cantidad.
 */
public record InvoiceTotals(BigDecimal invoiced, BigDecimal collected, BigDecimal outstanding, long count) {}
