package com.sanigest.gateway.dtos.payable;

/** Row of the aging of balances: what is owed to a supplier, by days overdue. */
public record SupplierAgingBody(
    String supplierId,
    String supplierName,
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus
) {}
