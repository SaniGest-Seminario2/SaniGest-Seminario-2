package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Cobro o pago a proveedor registrado (inmutable). {@code createdBy} es el nombre visible de quien lo registró. */
public record PaymentBody(
    String id,
    String number,
    String amount,
    String paymentDate,
    String method,
    String reference,
    String notes,
    String createdBy,
    Instant createdAt
) {}
