package com.sanigest.gateway.dtos;

import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Supplier in REST responses. Optional fields without a value are returned as {@code null} (also {@code category}
 * without a category and {@code creditTermDays} with cash payment). {@code createdBy} is the internal UUID of the
 * user who recorded it.
 */
public record SupplierBody(
    String id,
    long companyId,
    String name,
    @Nullable String taxId,
    @Nullable String contactName,
    @Nullable String phone,
    @Nullable String email,
    @Nullable String address,
    @Values(of = SupplyType.class) String supplyType,
    @Values(of = SupplierCategory.class) @Nullable String category,
    @Values(of = SupplierPaymentTerm.class) String paymentTerm,
    @Values({"15", "30", "60", "90"}) @Nullable Integer creditTermDays,
    @Values(of = SupplierStatus.class) String status,
    @Nullable String notes,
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
