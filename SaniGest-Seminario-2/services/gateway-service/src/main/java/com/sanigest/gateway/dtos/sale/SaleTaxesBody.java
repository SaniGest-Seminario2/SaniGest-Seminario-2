package com.sanigest.gateway.dtos.sale;

/** What an invoice or a credit note includes in the total besides the amount and its ITBIS. */
public record SaleTaxesBody(String selectiveTax, String otherTaxes, String legalTip) {}
