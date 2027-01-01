package com.sanigest.company.entity;

import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.company.enums.type.FiscalReceiptType;
import com.sanigest.company.enums.type.InvoicingMode;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A company's settings (one row per company; the key is the company's id). The range rules live in
 * {@code CompanySettingsValidator} and are reinforced with {@code ck_company_settings_values}.
 * <p>
 * {@code version} is managed by hand (not {@code @Version}): the use case locks the row with {@code FOR UPDATE},
 * compares the version the client read and increments it by 1 on each change. That way the first saved version is 1
 * and {@code 0} is left for "never saved".
 */
@Entity
@Table(name = "company_settings")
public class CompanySettings {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    @Column(nullable = false)
    private long version;

    // General
    @Column(nullable = false, length = 10) private String language;
    @Column(nullable = false, length = 50) private String timezone;
    @Column(name = "fiscal_year_start_month", nullable = false) private int fiscalYearStartMonth;
    @Column(name = "quantity_decimals", nullable = false) private int quantityDecimals;

    // Tax
    @Column(name = "itbis_rate", nullable = false, precision = 5, scale = 2) private BigDecimal itbisRate;
    @Enumerated(EnumType.STRING) @Column(name = "invoicing_mode", nullable = false, length = 20) private InvoicingMode invoicingMode;
    /** Enabled types separated by commas ({@code "B01,B02"}); empty = all. */
    @Column(name = "enabled_receipt_types", nullable = false, length = 50) private String enabledReceiptTypes;

    // Finance
    @Column(name = "default_credit_term_days", nullable = false) private int defaultCreditTermDays;

    // Inventory
    @Column(name = "low_stock_alert", nullable = false) private boolean lowStockAlert;
    @Column(name = "allow_negative_stock", nullable = false) private boolean allowNegativeStock;
    /** Separated by commas ({@code "30,15,7"}); empty = no warning. */
    @Column(name = "expiry_alert_days", nullable = false, length = 30) private String expiryAlertDays;

    // Documents
    @Column(name = "invoice_display_name", nullable = false, length = 150) private String invoiceDisplayName;
    @Column(name = "invoice_footer", nullable = false, length = 300) private String invoiceFooter;
    @Column(name = "quote_prefix", nullable = false, length = 10) private String quotePrefix;
    @Column(name = "receipt_prefix", nullable = false, length = 10) private String receiptPrefix;
    @Column(name = "show_contact", nullable = false) private boolean showContact;
    @Column(name = "email_invoice_on_issue", nullable = false, columnDefinition = "boolean default false not null")
    private boolean emailInvoiceOnIssue;

    /** Internal UUID (User Service) of whoever saved last. */
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected CompanySettings() {}

    /** The company's first saved settings: version 1. */
    public static CompanySettings create(Long companyId, CompanySettingsValues values, UUID actorId) {
        var settings = new CompanySettings();
        settings.companyId = Objects.requireNonNull(companyId, "companyId");
        settings.version = 1;
        settings.assign(values, actorId);
        return settings;
    }

    /** Replaces all the values and raises the version. */
    public void replace(CompanySettingsValues values, UUID actorId) {
        assign(values, actorId);
        version++;
    }

    /** PostgreSQL stores microseconds: truncating prevents the PUT's response from differing from the next GET's. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PrePersist
    protected void onCreate() {
        Instant now = now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = now();
    }

    private void assign(CompanySettingsValues values, UUID actorId) {
        var general = values.general();
        language = general.language();
        timezone = general.timezone();
        fiscalYearStartMonth = general.fiscalYearStartMonth();
        quantityDecimals = general.quantityDecimals();

        var fiscal = values.fiscal();
        itbisRate = fiscal.itbisRate();
        invoicingMode = fiscal.invoicingMode();
        enabledReceiptTypes = fiscal.enabledReceiptTypes().stream().map(Enum::name).collect(Collectors.joining(","));

        defaultCreditTermDays = values.finance().defaultCreditTermDays();

        lowStockAlert = values.inventory().lowStockAlert();
        allowNegativeStock = values.inventory().allowNegativeStock();
        expiryAlertDays = values.inventory().expiryAlertDays().stream().map(String::valueOf).collect(Collectors.joining(","));

        var documents = values.documents();
        invoiceDisplayName = documents.invoiceDisplayName();
        invoiceFooter = documents.invoiceFooter();
        quotePrefix = documents.quotePrefix();
        receiptPrefix = documents.receiptPrefix();
        showContact = documents.showContact();
        emailInvoiceOnIssue = documents.emailInvoiceOnIssue();

        updatedBy = Objects.requireNonNull(actorId, "actorId");
    }

    public CompanySettingsValues toValues() {
        List<FiscalReceiptType> receipts = enabledReceiptTypes == null || enabledReceiptTypes.isBlank() ? List.of()
            : Arrays.stream(enabledReceiptTypes.split(",")).map(FiscalReceiptType::valueOf).toList();
        List<Integer> alertDays = expiryAlertDays.isEmpty() ? List.of()
            : Arrays.stream(expiryAlertDays.split(",")).map(Integer::valueOf).toList();
        return new CompanySettingsValues(
            new CompanySettingsValues.General(language, timezone, fiscalYearStartMonth, quantityDecimals),
            new CompanySettingsValues.Fiscal(itbisRate, invoicingMode, receipts),
            new CompanySettingsValues.Finance(defaultCreditTermDays),
            new CompanySettingsValues.Inventory(lowStockAlert, allowNegativeStock, alertDays),
            new CompanySettingsValues.Documents(invoiceDisplayName, invoiceFooter, quotePrefix, receiptPrefix, showContact,
                emailInvoiceOnIssue));
    }

    public Long getCompanyId() { return companyId; }
    public long getVersion() { return version; }
    public String getLanguage() { return language; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
