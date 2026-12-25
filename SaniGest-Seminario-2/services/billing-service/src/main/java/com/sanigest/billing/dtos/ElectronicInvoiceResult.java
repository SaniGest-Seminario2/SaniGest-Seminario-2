package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.ElectronicStatus;

import java.time.Instant;

/**
 * Respuesta del proveedor de facturación electrónica. Los datos del sello ({@code trackId}, {@code securityCode},
 * {@code qrUrl} y {@code signedAt}) son {@code null} al consultar un envío que ya los tenía.
 *
 * @param message motivo del rechazo u observación; {@code null} si no hay
 */
public record ElectronicInvoiceResult(ElectronicStatus status, String message, String trackId, String securityCode,
        String qrUrl, Instant signedAt) {}
