package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Customer in REST responses. Optional fields without a value are returned as {@code null}. {@code createdBy} is the
 * internal UUID of the user who recorded it; {@code version} is sent back when editing.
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
    /** No personal data: an accidental log must not record document, email, phone numbers or address. */
    @Override
    public String toString() {
        return "CustomerBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
