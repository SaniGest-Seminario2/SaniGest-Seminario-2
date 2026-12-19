package com.sanigest.gateway.dtos;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * Ficha de un proveedor: los campos de {@link SupplierBody} al mismo nivel, más {@code version} (se devuelve tal cual en
 * el PUT) y {@code outstandingBalance}, que corresponde a Cuentas por pagar y hoy es siempre {@code null}.
 */
public record SupplierDetailBody(@JsonUnwrapped SupplierBody supplier, long version, String outstandingBalance) {}
