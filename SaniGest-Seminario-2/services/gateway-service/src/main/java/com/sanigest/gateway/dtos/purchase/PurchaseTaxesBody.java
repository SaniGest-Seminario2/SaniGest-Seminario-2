package com.sanigest.gateway.dtos.purchase;

/**
 * What the 606 asks for about an invoice besides the ITBIS invoiced. {@code selectiveTax}, {@code otherTaxes} and
 * {@code legalTip} are inside the total; {@code itbisToCost} and {@code itbisProportional} are part of the ITBIS.
 */
public record PurchaseTaxesBody(String selectiveTax, String otherTaxes, String legalTip, String itbisToCost,
    String itbisProportional) {}
