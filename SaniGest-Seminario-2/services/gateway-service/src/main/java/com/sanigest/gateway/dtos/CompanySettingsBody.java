package com.sanigest.gateway.dtos;

import com.sanigest.gateway.openapi.Values;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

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
    @Nullable Instant updatedAt,
    @Nullable String updatedBy
) {
    public record General(
        @Values({"es-DO", "en-US"}) String language,
        @Values("America/Santo_Domingo") String timezone,
        @Values({"1", "4", "7", "10"}) int fiscalYearStartMonth,
        @Values({"0", "1", "2", "3", "4"}) int quantityDecimals
    ) {}

    public record Fiscal(
        @Values({"18.00", "16.00", "0.00"}) String itbisRate,
        @Values({"UNSET", "ELECTRONIC", "TRADITIONAL"}) String invoicingMode,
        @Values({"B01", "B02", "B14", "B15"}) List<String> enabledReceiptTypes
    ) {}

    public record Finance(int defaultCreditTermDays) {}

    /** {@code expiryAlertDays}: days before its expiry date at which a lot is warned about, from most to fewest. */
    public record Inventory(boolean lowStockAlert, boolean allowNegativeStock, List<Integer> expiryAlertDays) {}

    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
        boolean showContact, boolean emailInvoiceOnIssue) {}

    /** Without the company's names or texts. */
    @Override
    public String toString() {
        return "CompanySettingsBody[companyId=" + companyId + ", version=" + version + "]";
    }
}
