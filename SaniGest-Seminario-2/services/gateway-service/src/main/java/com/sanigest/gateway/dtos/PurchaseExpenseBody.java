package com.sanigest.gateway.dtos;

/** An expense's block: amount without ITBIS, rate and the calculated amounts. */
public record PurchaseExpenseBody(
    String category,
    String concept,
    String amount,
    String itbisRate,
    String itbis,
    String total
) {}
