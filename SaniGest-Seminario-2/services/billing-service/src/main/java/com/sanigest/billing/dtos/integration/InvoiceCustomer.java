package com.sanigest.billing.dtos.integration;

import java.util.UUID;

/**
 * What an invoice needs from the customer: name and document (they are stored), whether they are active and their email
 * (not stored on the invoice: it is only used to send it when issuing). SENSITIVE: neither the document nor the email
 * is logged.
 *
 * @param email {@code null} if the customer has no email address
 * @param category how customer-service classifies them ({@code WHOLESALE}...), which decides their prices; {@code null} if it was not read
 */
public record InvoiceCustomer(UUID id, String name, String taxId, boolean active, String email, String category) {

    public InvoiceCustomer(UUID id, String name, String taxId, boolean active, String email) {
        this(id, name, taxId, active, email, null);
    }

    public InvoiceCustomer(UUID id, String name, String taxId, boolean active) {
        this(id, name, taxId, active, null);
    }

    @Override
    public String toString() {
        return "InvoiceCustomer[id=" + id + ", active=" + active + "]";
    }
}
