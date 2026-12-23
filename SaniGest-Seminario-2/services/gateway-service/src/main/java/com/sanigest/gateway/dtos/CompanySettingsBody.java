package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Configuración de una empresa en las respuestas REST. El dinero y la tasa de ITBIS van como texto decimal con 2
 * decimales ({@code "1500.50"}), nunca como número. {@code version = 0} indica valores por defecto aún no guardados;
 * entonces {@code updatedAt} y {@code updatedBy} son nulos.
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
    public record General(String language, String timezone, int fiscalYearStartMonth, String dateFormat,
        int quantityDecimals) {}

    public record Fiscal(String itbisRate, String invoicingMode, List<String> enabledReceiptTypes) {}

    /** {@code openingDate}: fecha de negocio {@code YYYY-MM-DD} o {@code null}. */
    public record Finance(String openingDate, String openingCash, String openingPettyCash, String openingBank,
        String openingCardsReceivable, int defaultCreditTermDays) {}

    public record Inventory(String mainWarehouseName, String valuationMethod, boolean lowStockAlert,
        boolean blockSalesWithoutStock) {}

    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
        boolean showLogo, boolean showContact, boolean emailInvoiceOnIssue) {}

    /** Sin saldos ni nombres: un log accidental no debe registrar datos financieros de la empresa. */
    @Override
    public String toString() {
        return "CompanySettingsBody[companyId=" + companyId + ", version=" + version + "]";
    }
}
