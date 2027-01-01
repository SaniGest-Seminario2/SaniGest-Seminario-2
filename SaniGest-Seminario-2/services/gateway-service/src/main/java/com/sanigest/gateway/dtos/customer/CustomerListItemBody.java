package com.sanigest.gateway.dtos.customer;

import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Row of the customer list. {@code outstandingBalance} is always {@code null}: Customer Service does not know the
 * invoices; the balance is requested from {@code /receivables/customer-balances}.
 * SENSITIVE: document and phone number.
 */
public record CustomerListItemBody(
    String id,
    @AllowedValues(of = CustomerType.class) String customerType,
    String fullName,
    @Nullable String taxId,
    @Nullable String primaryPhone,
    @AllowedValues(of = PaymentTerm.class) String paymentTerm,
    @AllowedValues(of = CustomerStatus.class) String status,
    @Nullable String outstandingBalance
) {

    @Override
    public String toString() {
        return "CustomerListItemBody[id=" + id + "]";
    }
}
