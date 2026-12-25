package com.sanigest.purchasing.dtos;

import java.util.UUID;

/** Saldo pendiente de un proveedor por antigüedad. {@code supplierName}: como figura en sus documentos. */
public record SupplierAging(UUID supplierId, String supplierName, AgingBalances balances) {}
