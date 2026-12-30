package com.sanigest.gateway.dtos;

/**
 * Row of the customer list. {@code outstandingBalance} is always {@code null}: Customer Service does not know the
 * invoices; the balance is requested from {@code /receivables/customer-balances}.
 * SENSITIVE: document and phone number.
 */
public record CustomerListItemBody(
    String id,
    String customerType,
    String fullName,
    String taxId,
    String primaryPhone,
    String paymentTerm,
    String status,
    String outstandingBalance
) {

    @Override
    public String toString() {
        return "CustomerListItemBody[id=" + id + "]";
    }
}
