package com.sanigest.billing.dtos.integration;

import com.sanigest.billing.entity.embeddable.IssuerDetails;

/**
 * Company issuing the invoice, as stored and printed.
 *
 * @param name       name shown on the invoice
 * @param taxId      RNC or national ID
 * @param electronic whether the invoice is sent to the DGII
 * @param details    legal name and address; {@code null} if unknown
 */
public record InvoiceIssuer(String name, String taxId, boolean electronic, IssuerDetails details) {

    public InvoiceIssuer(String name, String taxId, boolean electronic) {
        this(name, taxId, electronic, null);
    }
}
