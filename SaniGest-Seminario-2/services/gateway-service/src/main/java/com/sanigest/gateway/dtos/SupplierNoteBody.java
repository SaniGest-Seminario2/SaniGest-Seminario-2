package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Nota de crédito o débito de un proveedor ({@code NPR-000123}). {@code settled} es el dinero que movió; si es
 * {@code "0.00"}, solo cambió el saldo y el medio y la cuenta son {@code null}.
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

    /** Sin NCF, motivo ni importes. */
    @Override
    public String toString() {
        return "SupplierNoteBody[id=" + id + ", number=" + number + "]";
    }
}
