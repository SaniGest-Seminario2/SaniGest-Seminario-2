package com.sanigest.company.entity;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.enums.DateFormat;
import com.sanigest.company.enums.FiscalReceiptType;
import com.sanigest.company.enums.InventoryValuationMethod;
import com.sanigest.company.enums.InvoicingMode;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Configuración de una empresa (una fila por empresa; la clave es el id de la empresa). Las reglas de rango viven en
 * {@code CompanySettingsValidator} y se refuerzan con CHECK en {@code db/company-settings.sql}.
 * <p>
 * {@code version} se gestiona a mano (no {@code @Version}): el caso de uso bloquea la fila con {@code FOR UPDATE},
 * compara la versión que leyó el cliente y la incrementa en 1 por cada cambio. Así la primera versión guardada es 1 y
 * {@code 0} queda para "nunca guardada".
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
    @Enumerated(EnumType.STRING) @Column(name = "date_format", nullable = false, length = 20) private DateFormat dateFormat;
    @Column(name = "quantity_decimals", nullable = false) private int quantityDecimals;

    // Fiscal
    @Column(name = "itbis_rate", nullable = false, precision = 5, scale = 2) private BigDecimal itbisRate;
    @Enumerated(EnumType.STRING) @Column(name = "invoicing_mode", nullable = false, length = 20) private InvoicingMode invoicingMode;
    /** Tipos habilitados separados por coma ({@code "B01,B02"}); vacío = ninguno. */
    @Column(name = "enabled_receipt_types", nullable = false, length = 50) private String enabledReceiptTypes;

    // Finanzas
    @Column(name = "opening_date") private LocalDate openingDate;
    @Column(name = "opening_cash", nullable = false, precision = 15, scale = 2) private BigDecimal openingCash;
    @Column(name = "opening_petty_cash", nullable = false, precision = 15, scale = 2) private BigDecimal openingPettyCash;
    @Column(name = "opening_bank", nullable = false, precision = 15, scale = 2) private BigDecimal openingBank;
    @Column(name = "opening_cards_receivable", nullable = false, precision = 15, scale = 2) private BigDecimal openingCardsReceivable;
    @Column(name = "default_credit_term_days", nullable = false) private int defaultCreditTermDays;

    // Inventario
    @Column(name = "main_warehouse_name", nullable = false, length = 100) private String mainWarehouseName;
    @Enumerated(EnumType.STRING) @Column(name = "valuation_method", nullable = false, length = 20) private InventoryValuationMethod valuationMethod;
    @Column(name = "low_stock_alert", nullable = false) private boolean lowStockAlert;
    @Column(name = "block_sales_without_stock", nullable = false) private boolean blockSalesWithoutStock;

    // Documentos
    @Column(name = "invoice_display_name", nullable = false, length = 150) private String invoiceDisplayName;
    @Column(name = "invoice_footer", nullable = false, length = 300) private String invoiceFooter;
    @Column(name = "quote_prefix", nullable = false, length = 10) private String quotePrefix;
    @Column(name = "receipt_prefix", nullable = false, length = 10) private String receiptPrefix;
    @Column(name = "show_logo", nullable = false) private boolean showLogo;
    @Column(name = "show_contact", nullable = false) private boolean showContact;
    // DEFAULT: ddl-auto=update añade la columna a filas existentes sin romper el NOT NULL.
    @Column(name = "email_invoice_on_issue", nullable = false, columnDefinition = "boolean default false not null")
    private boolean emailInvoiceOnIssue;

    /** UUID interno (User Service) de quien guardó por última vez. */
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected CompanySettings() {}

    /** Primera configuración guardada de la empresa: versión 1. */
    public static CompanySettings create(Long companyId, CompanySettingsValues values, UUID actorId) {
        var settings = new CompanySettings();
        settings.companyId = Objects.requireNonNull(companyId, "companyId");
        settings.version = 1;
        settings.assign(values, actorId);
        return settings;
    }

    /** Reemplaza todos los valores y sube la versión. */
    public void replace(CompanySettingsValues values, UUID actorId) {
        assign(values, actorId);
        version++;
    }

    /** PostgreSQL guarda microsegundos: truncar evita que la respuesta del PUT difiera de la del GET siguiente. */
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
        var g = values.general();
        language = g.language();
        timezone = g.timezone();
        fiscalYearStartMonth = g.fiscalYearStartMonth();
        dateFormat = g.dateFormat();
        quantityDecimals = g.quantityDecimals();

        var f = values.fiscal();
        itbisRate = f.itbisRate();
        invoicingMode = f.invoicingMode();
        enabledReceiptTypes = f.enabledReceiptTypes().stream().map(Enum::name).collect(Collectors.joining(","));

        var fin = values.finance();
        openingDate = fin.openingDate();
        openingCash = fin.openingCash();
        openingPettyCash = fin.openingPettyCash();
        openingBank = fin.openingBank();
        openingCardsReceivable = fin.openingCardsReceivable();
        defaultCreditTermDays = fin.defaultCreditTermDays();

        var i = values.inventory();
        mainWarehouseName = i.mainWarehouseName();
        valuationMethod = i.valuationMethod();
        lowStockAlert = i.lowStockAlert();
        blockSalesWithoutStock = i.blockSalesWithoutStock();

        var d = values.documents();
        invoiceDisplayName = d.invoiceDisplayName();
        invoiceFooter = d.invoiceFooter();
        quotePrefix = d.quotePrefix();
        receiptPrefix = d.receiptPrefix();
        showLogo = d.showLogo();
        showContact = d.showContact();
        emailInvoiceOnIssue = d.emailInvoiceOnIssue();

        updatedBy = Objects.requireNonNull(actorId, "actorId");
    }

    public CompanySettingsValues toValues() {
        List<FiscalReceiptType> receipts = enabledReceiptTypes == null || enabledReceiptTypes.isBlank() ? List.of()
            : Arrays.stream(enabledReceiptTypes.split(",")).map(FiscalReceiptType::valueOf).toList();
        return new CompanySettingsValues(
            new CompanySettingsValues.General(language, timezone, fiscalYearStartMonth, dateFormat, quantityDecimals),
            new CompanySettingsValues.Fiscal(itbisRate, invoicingMode, receipts),
            new CompanySettingsValues.Finance(openingDate, openingCash, openingPettyCash, openingBank,
                openingCardsReceivable, defaultCreditTermDays),
            new CompanySettingsValues.Inventory(mainWarehouseName, valuationMethod, lowStockAlert, blockSalesWithoutStock),
            new CompanySettingsValues.Documents(invoiceDisplayName, invoiceFooter, quotePrefix, receiptPrefix, showLogo,
                showContact, emailInvoiceOnIssue));
    }

    public Long getCompanyId() { return companyId; }
    public long getVersion() { return version; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
