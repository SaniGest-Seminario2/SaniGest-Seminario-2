package com.sanigest.gateway.dtos;

/** What a supplier's document adds to its total besides the amount and its ITBIS. */
public record AddedTaxesBody(String selectiveTax, String otherTaxes, String legalTip) {}
