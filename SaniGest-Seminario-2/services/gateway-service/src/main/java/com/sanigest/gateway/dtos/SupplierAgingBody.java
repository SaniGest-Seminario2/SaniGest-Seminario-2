package com.sanigest.gateway.dtos;

/** Fila de la antigüedad de saldos: lo que se debe a un proveedor, por días de atraso. */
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
