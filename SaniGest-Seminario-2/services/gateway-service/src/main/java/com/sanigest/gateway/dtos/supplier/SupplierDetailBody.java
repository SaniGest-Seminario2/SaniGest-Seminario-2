package com.sanigest.gateway.dtos.supplier;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import org.jspecify.annotations.Nullable;

/**
 * A supplier's record: the fields of {@link SupplierBody} at the same level, plus {@code version} (returned as is in the
 * PUT) and {@code outstandingBalance}, what is owed to them in Cuentas por pagar ({@code null} without permission to see
 * it).
 */
public record SupplierDetailBody(
    @JsonUnwrapped SupplierBody supplier,
    long version,
    @Nullable String outstandingBalance
) {}
