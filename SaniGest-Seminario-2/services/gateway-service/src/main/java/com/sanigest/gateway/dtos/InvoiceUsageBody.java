package com.sanigest.gateway.dtos;

/** Facturas emitidas en el mes en curso; {@code max} es {@code null} si el plan no las limita. */
public record InvoiceUsageBody(int used, Integer max) {}
