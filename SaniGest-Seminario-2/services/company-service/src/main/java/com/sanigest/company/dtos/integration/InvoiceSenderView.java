package com.sanigest.company.dtos.integration;

import com.sanigest.company.enums.type.FiscalReceiptType;

import java.util.List;

/**
 * What Billing Service needs from the company to send an invoice: the visible name (name on invoices or, if empty, the trade one), the
 * company's email, whether sending on issue is turned on, the invoice
 * footer, its RNC, whether it invoices electronically and what the DGII requires on the printed one: legal name and address. Also the
 * prefixes of its quotes and receipts, the receipts it issues (empty = all), whether the documents carry its email and what its plan
 * includes, and its language.
 */
public record InvoiceSenderView(Long companyId, String displayName, String email, boolean emailInvoiceOnIssue,
        String invoiceFooter, String taxId, boolean electronicInvoicing, String legalName, String address,
        String municipality, String province, String quotePrefix, boolean collectionReminders,
        boolean bankReconciliation, String receiptPrefix, List<FiscalReceiptType> receiptTypes, boolean showContact,
        String language) {}
