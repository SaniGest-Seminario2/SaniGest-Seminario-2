package com.sanigest.gateway.dtos;

/** Bloque de un gasto: importe sin ITBIS, tasa y los importes calculados. */
public record PurchaseExpenseBody(
    String category,
    String concept,
    String amount,
    String itbisRate,
    String itbis,
    String total
) {}
