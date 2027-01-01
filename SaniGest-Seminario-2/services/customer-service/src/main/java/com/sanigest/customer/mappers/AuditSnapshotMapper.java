package com.sanigest.customer.mappers;

import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.customer.entity.Customer;

/**
 * What the audit log compares of a customer. The codes of the fields are part of what is stored: the screens translate them,
 * so they are not renamed.
 */
public final class AuditSnapshotMapper {

    private AuditSnapshotMapper() {}

    /** Of the email and the phones, the log only tells that they changed. */
    public static DocumentSnapshot of(Customer customer) {
        return new DocumentSnapshot()
            .with("name", customer.getFullName())
            .with("type", customer.getCustomerType())
            .with("taxId", customer.getTaxId())
            .with("status", customer.getStatus())
            .with("category", customer.getCategory())
            .with("receiptType", customer.getFiscalReceiptType())
            .with("paymentTerm", customer.getPaymentTerm())
            .withHidden("email", customer.getEmail())
            .withHidden("primaryPhone", customer.getPrimaryPhone())
            .withHidden("secondaryPhone", customer.getSecondaryPhone())
            .with("address", customer.getAddress())
            .with("province", customer.getProvince())
            .with("municipality", customer.getMunicipality())
            .with("country", customer.getCountry())
            .with("notes", customer.getNotes());
    }
}
