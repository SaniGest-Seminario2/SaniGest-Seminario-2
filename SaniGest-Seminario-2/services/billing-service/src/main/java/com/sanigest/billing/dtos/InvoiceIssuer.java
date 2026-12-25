package com.sanigest.billing.dtos;

/**
 * Empresa que emite la factura, tal como queda guardada e impresa.
 *
 * @param name       nombre que muestra la factura
 * @param taxId      RNC o cédula
 * @param electronic si la factura se envía a la DGII
 */
public record InvoiceIssuer(String name, String taxId, boolean electronic) {}
