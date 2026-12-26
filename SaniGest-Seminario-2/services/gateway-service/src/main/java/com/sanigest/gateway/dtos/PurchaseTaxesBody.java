package com.sanigest.gateway.dtos;

/**
 * Lo que pide el 606 de una factura además del ITBIS facturado. {@code selectiveTax}, {@code otherTaxes} y {@code legalTip}
 * están dentro del total; {@code itbisToCost} e {@code itbisProportional} son parte del ITBIS.
 */
public record PurchaseTaxesBody(String selectiveTax, String otherTaxes, String legalTip, String itbisToCost,
    String itbisProportional) {}
