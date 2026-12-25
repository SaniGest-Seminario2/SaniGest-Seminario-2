package com.sanigest.billing.dtos;

/** Facturas emitidas en el mes en curso y las que incluye el plan ({@code max} 0 = sin límite). */
public record InvoiceUsage(int used, int max) {}
