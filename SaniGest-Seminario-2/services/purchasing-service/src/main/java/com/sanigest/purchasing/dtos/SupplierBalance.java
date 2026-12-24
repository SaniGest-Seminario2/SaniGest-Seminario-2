package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Saldo pendiente de un proveedor: la suma de sus cuentas por pagar. */
public record SupplierBalance(UUID supplierId, BigDecimal outstanding) {}
