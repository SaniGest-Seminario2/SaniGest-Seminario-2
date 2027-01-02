package com.sanigest.billing.dtos.integration;

import com.sanigest.billing.entity.embeddable.IssuerDetails;
import com.sanigest.billing.enums.type.InvoiceReceiptType;

import java.util.Set;

/**
 * Company data to issue an invoice and send it by email (Company Service's {@code GetInvoiceSender}).
 *
 * @param companyName       name shown on the invoice
 * @param email             the company's contact email; {@code null} if it has none
 * @param emailOnIssue      whether the company turned on "Enviar factura por correo al emitir"
 * @param invoiceFooter     invoice footer; {@code null} if there is none
 * @param taxId             the company's RNC or national ID
 * @param electronicInvoicing whether the company's invoicing mode is electronic
 * @param details           legal name, address and email; {@code null} if unknown
 * @param receiptSeries     traditional series ({@code B01}...) of the receipts it issues; empty, all
 * @param language          the company's, to write to its customers; {@code null} if unknown
 */
public record InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter,
        String taxId, boolean electronicInvoicing, IssuerDetails details, Set<String> receiptSeries,
        String language) {

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter, String taxId,
            boolean electronicInvoicing) {
        this(companyName, email, emailOnIssue, invoiceFooter, taxId, electronicInvoicing, null, Set.of(), null);
    }

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter) {
        this(companyName, email, emailOnIssue, invoiceFooter, null, false);
    }

    public boolean issues(InvoiceReceiptType type) {
        return receiptSeries.isEmpty() || receiptSeries.contains(type.series(false));
    }

    /** The issuer. @param electronicAvailable whether an electronic invoicing provider is configured */
    public InvoiceIssuer issuer(boolean electronicAvailable) {
        return new InvoiceIssuer(companyName, taxId, electronicAvailable && electronicInvoicing, details);
    }

    /** Without email or footer. */
    @Override
    public String toString() {
        return "InvoiceSender[emailOnIssue=" + emailOnIssue + "]";
    }
}
