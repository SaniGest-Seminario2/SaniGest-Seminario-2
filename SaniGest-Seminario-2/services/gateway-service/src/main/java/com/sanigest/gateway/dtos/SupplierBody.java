package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Proveedor en las respuestas REST. Los campos opcionales sin valor se devuelven como {@code null} (también
 * {@code category} sin categoría y {@code creditTermDays} con pago de contado). {@code createdBy} es el UUID interno
 * del usuario que lo registró.
 */
public record SupplierBody(
    String id,
    long companyId,
    String name,
    String taxId,
    String contactName,
    String phone,
    String email,
    String address,
    String supplyType,
    String category,
    String paymentTerm,
    Integer creditTermDays,
    String status,
    String notes,
    String createdBy,
    Instant createdAt,
    Instant updatedAt
) {
    /** Sin datos de contacto: un log accidental no debe registrar documento, correo, teléfono ni dirección. */
    @Override
    public String toString() {
        return "SupplierBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
