package com.sanigest.gateway.dtos.supplier;

import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Row of the supplier list. {@code outstandingBalance} (string with 2 decimals) is what is owed to them in Cuentas por
 * pagar; {@code null} if the user cannot see them.
 */
public record SupplierListItemBody(
    String id,
    String name,
    @Nullable String taxId,
    @Nullable String contactName,
    @Nullable String phone,
    @AllowedValues(of = SupplierCategory.class) @Nullable String category,
    @AllowedValues(of = SupplierPaymentTerm.class) String paymentTerm,
    @AllowedValues(of = SupplierStatus.class) String status,
    @Nullable String outstandingBalance
) {

    /** Without document, contact or phone number: an accidental log must not record personal data. */
    @Override
    public String toString() {
        return "SupplierListItemBody[id=" + id + ", status=" + status + "]";
    }
}
