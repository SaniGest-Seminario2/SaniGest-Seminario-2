package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * A supplier's credit or debit note ({@code NPR-000123}). {@code settled} is the money it moved; if it is
 * {@code "0.00"}, only the balance changed and the method and the account are {@code null}.
 */
public record SupplierNoteBody(
    String id,
    String number,
    String kind,
    String ncf,
    String noteDate,
    String reason,
    String goodsAmount,
    String servicesAmount,
    String itbis,
    AddedTaxesBody taxes,
    String total,
    String settled,
    String paymentMethod,
    String paymentAccount,
    String paymentReference,
    List<ReceptionBody.Line> returned,
    String createdBy,
    Instant createdAt
) {

    /** Without NCF, reason or amounts. */
    @Override
    public String toString() {
        return "SupplierNoteBody[id=" + id + ", number=" + number + "]";
    }
}
