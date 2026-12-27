package com.sanigest.gateway.dtos;

/** Lo que un documento del proveedor suma a su total además del importe y su ITBIS. */
public record AddedTaxesBody(String selectiveTax, String otherTaxes, String legalTip) {}
