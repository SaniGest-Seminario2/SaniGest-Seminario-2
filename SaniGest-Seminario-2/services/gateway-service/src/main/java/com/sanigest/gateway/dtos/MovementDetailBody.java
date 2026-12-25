package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Detalle de un movimiento: su fila más cuenta, tercero y auditoría. {@code account} es {@code null} en lo registrado
 * antes de pedir la cuenta; {@code sourceId} es la factura o la compra ({@code null} si es manual); {@code createdBy}, un
 * nombre ({@code null} en ventas y compras de contado). Los datos de la anulación y {@code support} son {@code null} si no
 * los hay.
 */
public record MovementDetailBody(String id, String number, String date, String concept, String category, String type,
        String origin, String method, String amount, boolean voided, MoneyAccountBody.Ref account,
        MoneyAccountBody.Ref destinationAccount, String party, String reference, String notes, String sourceId,
        String createdBy, Instant createdAt, String voidReason, String voidedBy, Instant voidedAt, Support support) {

    /** Datos del archivo; el contenido se descarga aparte. */
    public record Support(String fileName, String contentType, int size, String uploadedBy, Instant uploadedAt) {}
}
