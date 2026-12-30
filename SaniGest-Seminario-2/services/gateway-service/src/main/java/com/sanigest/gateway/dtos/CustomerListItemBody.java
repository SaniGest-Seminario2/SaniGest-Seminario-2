package com.sanigest.gateway.dtos;

import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.openapi.Values;

import org.jspecify.annotations.Nullable;

/**
 * Row of the customer list. {@code outstandingBalance} is always {@code null}: Customer Service does not know the
 * invoices; the balance is requested from {@code /receivables/customer-balances}.
 * SENSITIVE: document and phone number.
 */
public record CustomerListItemBody(
    String id,
    @Values(of = CustomerType.class) String customerType,
    String fullName,
    @Nullable String taxId,
    @Nullable String primaryPhone,
    @Values(of = PaymentTerm.class) String paymentTerm,
    @Values(of = CustomerStatus.class) String status,
    @Nullable String outstandingBalance
) {

    @Override
    public String toString() {
        return "CustomerListItemBody[id=" + id + "]";
    }
}
