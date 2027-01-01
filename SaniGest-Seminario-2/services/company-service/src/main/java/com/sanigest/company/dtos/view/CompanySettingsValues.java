package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.type.FiscalReceiptType;
import com.sanigest.company.enums.type.InvoicingMode;
import com.sanigest.validation.utils.text.LanguageTexts;
import com.sanigest.validation.utils.text.Languages;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * A company's settings in their 5 sections, already validated and normalized: money and the rate with scale 2, the
 * receipts without repeats and in the enum's order, and the alert days from most to fewest. That way two equal values are {@code equals} and saving without
 * changes is detected without comparing field by field.
 */
public record CompanySettingsValues(General general, Fiscal fiscal, Finance finance, Inventory inventory,
        Documents documents) {

    public static final String DEFAULT_TIMEZONE = "America/Santo_Domingo";
    private static final LanguageTexts TEXTS = LanguageTexts.load("documents");

    public CompanySettingsValues {
        Objects.requireNonNull(general, "general");
        Objects.requireNonNull(fiscal, "fiscal");
        Objects.requireNonNull(finance, "finance");
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(documents, "documents");
    }

    /**
     * {@code language}: that of the application for whoever has not chosen another in their profile, and that of the
     * invitation and subscription emails; it does not change the invoices.
     */
    public record General(String language, String timezone, int fiscalYearStartMonth, int quantityDecimals) {}

    /** With no receipt checked, the company can issue all of them. */
    public record Fiscal(BigDecimal itbisRate, InvoicingMode invoicingMode, List<FiscalReceiptType> enabledReceiptTypes) {
        public Fiscal {
            itbisRate = roundToCents(itbisRate);
            enabledReceiptTypes = enabledReceiptTypes == null ? List.of()
                : enabledReceiptTypes.stream().distinct().sorted().toList();
        }
    }

    public record Finance(int defaultCreditTermDays) {}

    /**
     * {@code allowNegativeStock}: selling more than there is leaves the stock below zero instead of being rejected.
     * {@code expiryAlertDays}: how many days before its expiry date a lot is warned about; empty = never.
     */
    public record Inventory(boolean lowStockAlert, boolean allowNegativeStock, List<Integer> expiryAlertDays) {
        public Inventory {
            expiryAlertDays = expiryAlertDays.stream().distinct().sorted(Comparator.reverseOrder()).toList();
        }
    }

    /**
     * Empty {@code invoiceDisplayName} = the trade name is used. {@code emailInvoiceOnIssue}: Billing Service emails the
     * invoice to the customer (if they have an email address) when issuing it. {@code showContact}: printed documents
     * carry the company's email.
     */
    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
            boolean showContact, boolean emailInvoiceOnIssue) {}

    /**
     * Default values of a company that never saved its settings (the mockup's): ITBIS 18%, fiscal year from January,
     * 2 decimals, 30-day credit, prefixes COT- and REC-. The language, also that of the footer, is that of the company's
     * country.
     */
    public static CompanySettingsValues defaults(String companyName, String country) {
        String language = Languages.languageOf(country);
        return new CompanySettingsValues(
            new General(language, DEFAULT_TIMEZONE, 1, 2),
            new Fiscal(new BigDecimal("18"), InvoicingMode.UNSET, List.of()),
            new Finance(30),
            new Inventory(true, false, List.of(30, 15, 7)),
            new Documents(companyName == null ? "" : companyName, TEXTS.text(language, "invoiceFooter"), "COT-", "REC-",
                true, false));
    }

    /** Scale 2 without implicit rounding: the validator already rejected more than 2 decimals. */
    private static BigDecimal roundToCents(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }
}
