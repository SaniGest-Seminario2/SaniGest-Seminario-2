package com.sanigest.gateway.dtos;

/** Lo que una factura o una nota de crédito lleva en el total además del importe y su ITBIS. */
public record SaleTaxesBody(String selectiveTax, String otherTaxes, String legalTip) {}
