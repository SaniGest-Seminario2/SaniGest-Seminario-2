package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.SupplierNoteKind;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A supplier's credit or debit note ({@code NPR-000123}). {@code settled} is the money it moved; if it is
 * {@code "0.00"}, only the balance changed and the method and the account are {@code null}.
 */
public record SupplierNoteBody(
    String id,
    String number,
    @AllowedValues(of = SupplierNoteKind.class) String kind,
    String ncf,
    String noteDate,
    String reason,
    String goodsAmount,
    String servicesAmount,
    String itbis,
    AddedTaxesBody taxes,
    String total,
    String settled,
    @AllowedValues(of = SupplierPaymentMethod.class) @Nullable String paymentMethod,
    @Nullable String paymentAccount,
    @Nullable String paymentReference,
    List<ReceptionBody.Line> returned,
    String createdBy,
    Instant createdAt,
    @Nullable String warehouseId
) {

    /** Without NCF, reason or amounts. */
    @Override
    public String toString() {
        return "SupplierNoteBody[id=" + id + ", number=" + number + "]";
    }
}
