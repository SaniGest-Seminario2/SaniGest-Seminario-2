package com.sanigest.gateway.dtos.receivable;

/** Row of the aging of balances: what a customer owes, by days overdue. */
public record CustomerAgingBody(
    String customerId,
    String customerName,
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus
) {}
