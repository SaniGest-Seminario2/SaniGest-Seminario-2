package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Supplier in REST responses. Optional fields without a value are returned as {@code null} (also {@code category}
 * without a category and {@code creditTermDays} with cash payment). {@code createdBy} is the internal UUID of the
 * user who recorded it.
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
    /** No contact data: an accidental log must not record document, email, phone number or address. */
    @Override
    public String toString() {
        return "SupplierBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
