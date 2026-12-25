package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Supplier;

import java.math.BigDecimal;

/** Proveedor con lo que se le debe. @param outstanding {@code null} si el usuario no puede ver cuentas por pagar */
public record SupplierDetail(Supplier supplier, BigDecimal outstanding) {}
