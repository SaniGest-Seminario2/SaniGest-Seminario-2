package com.sanigest.gateway.dtos.customer;

import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Customer in REST responses. Optional fields without a value are returned as {@code null}. {@code createdBy} is the
 * internal UUID of the user who recorded it; {@code version} is sent back when editing.
 */
public record CustomerBody(
    String id,
    long companyId,
    @AllowedValues(of = CustomerType.class) String customerType,
    String fullName,
    @Nullable String taxId,
    @Nullable String primaryPhone,
    @Nullable String email,
    @Nullable String secondaryPhone,
    @Nullable String address,
    @Nullable String province,
    @Nullable String municipality,
    String country,
    @AllowedValues(of = FiscalReceiptType.class) String fiscalReceiptType,
    @AllowedValues(of = PaymentTerm.class) String paymentTerm,
    @AllowedValues(of = CustomerCategory.class) String category,
    @AllowedValues(of = CustomerStatus.class) String status,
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
