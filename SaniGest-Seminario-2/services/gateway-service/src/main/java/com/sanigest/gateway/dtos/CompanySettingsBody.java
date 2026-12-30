package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * A company's settings in REST responses. The ITBIS rate goes as decimal text with 2 decimals
 * ({@code "18.00"}), never as a number. {@code version = 0} means default values not saved yet; then
 * {@code updatedAt} and {@code updatedBy} are null.
 */
public record CompanySettingsBody(
    long companyId,
    long version,
    General general,
    Fiscal fiscal,
    Finance finance,
    Inventory inventory,
    Documents documents,
    Instant updatedAt,
    String updatedBy
) {
    public record General(String language, String timezone, int fiscalYearStartMonth, int quantityDecimals) {}

    public record Fiscal(String itbisRate, String invoicingMode, List<String> enabledReceiptTypes) {}

    public record Finance(int defaultCreditTermDays) {}

    public record Inventory(boolean lowStockAlert) {}

    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
        boolean showContact, boolean emailInvoiceOnIssue) {}

    /** Without the company's names or texts. */
    @Override
    public String toString() {
        return "CompanySettingsBody[companyId=" + companyId + ", version=" + version + "]";
    }
}
