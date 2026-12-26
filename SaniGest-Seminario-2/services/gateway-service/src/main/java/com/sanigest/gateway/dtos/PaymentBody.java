package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Cobro o pago a proveedor registrado (inmutable). {@code createdBy} es el nombre visible de quien lo registró.
 * {@code amount} es lo que bajó el saldo; {@code net}, el dinero que se movió: {@code amount} menos lo retenido. Si todo
 * fue retención, {@code method} es {@code null}. {@code withholding} (concepto, tasa y base) solo está en los pagos a
 * proveedores que retuvieron algo.
 */
public record PaymentBody(
    String id,
    String number,
    String amount,
    String paymentDate,
    String method,
    String reference,
    String notes,
    String createdBy,
    Instant createdAt,
    String isrWithheld,
    String itbisWithheld,
    String net,
    WithholdingBody withholding
) {}
