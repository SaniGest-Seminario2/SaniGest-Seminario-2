package com.sanigest.gateway.dtos;

/**
 * Row of the supplier list. {@code outstandingBalance} (string with 2 decimals) is what is owed to them in Cuentas por
 * pagar; {@code null} if the user cannot see them.
 */
public record SupplierListItemBody(
    String id,
    String name,
    String taxId,
    String contactName,
    String phone,
    String category,
    String paymentTerm,
    String status,
    String outstandingBalance
) {

    /** Without document, contact or phone number: an accidental log must not record personal data. */
    @Override
    public String toString() {
        return "SupplierListItemBody[id=" + id + ", status=" + status + "]";
    }
}
