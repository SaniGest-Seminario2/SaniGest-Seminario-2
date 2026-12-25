package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Cliente en las respuestas REST. Los campos opcionales sin valor se devuelven como {@code null}. {@code createdBy} es
 * el UUID interno del usuario que lo registró; {@code version} se envía de vuelta al editar.
 */
public record CustomerBody(
    String id,
    long companyId,
    String customerType,
    String fullName,
    String taxId,
    String primaryPhone,
    String email,
    String secondaryPhone,
    String address,
    String province,
    String municipality,
    String country,
    String fiscalReceiptType,
    String paymentTerm,
    String category,
    String status,
    String notes,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    long version
) {
    /** Sin datos personales: un log accidental no debe registrar documento, correo, teléfonos ni dirección. */
    @Override
    public String toString() {
        return "CustomerBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
