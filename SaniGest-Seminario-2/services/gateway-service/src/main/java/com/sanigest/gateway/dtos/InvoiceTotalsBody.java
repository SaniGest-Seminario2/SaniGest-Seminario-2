package com.sanigest.gateway.dtos;

/** Totales de las facturas emitidas que cumplen el filtro (no solo la página; sin borradores). */
public record InvoiceTotalsBody(String invoiced, String collected, String outstanding, long count) {}
