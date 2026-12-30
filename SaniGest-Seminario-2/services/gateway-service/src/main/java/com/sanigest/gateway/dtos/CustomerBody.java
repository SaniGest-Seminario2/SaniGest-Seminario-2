package com.sanigest.gateway.dtos;

import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Customer in REST responses. Optional fields without a value are returned as {@code null}. {@code createdBy} is the
 * internal UUID of the user who recorded it; {@code version} is sent back when editing.
 */
public record CustomerBody(
    String id,
    long companyId,
    @Values(of = CustomerType.class) String customerType,
    String fullName,
    @Nullable String taxId,
    @Nullable String primaryPhone,
    @Nullable String email,
    @Nullable String secondaryPhone,
    @Nullable String address,
    @Nullable String province,
    @Nullable String municipality,
    String country,
    @Values(of = FiscalReceiptType.class) String fiscalReceiptType,
    @Values(of = PaymentTerm.class) String paymentTerm,
    @Values(of = CustomerCategory.class) String category,
    @Values(of = CustomerStatus.class) String status,
    @Nullable String notes,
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
