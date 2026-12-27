package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Configuración de una empresa en las respuestas REST. La tasa de ITBIS va como texto decimal con 2 decimales
 * ({@code "18.00"}), nunca como número. {@code version = 0} indica valores por defecto aún no guardados;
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
    public record General(String language, String timezone, int fiscalYearStartMonth, int quantityDecimals) {}

    public record Fiscal(String itbisRate, String invoicingMode, List<String> enabledReceiptTypes) {}

    public record Finance(int defaultCreditTermDays) {}

    public record Inventory(boolean lowStockAlert) {}

    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
        boolean showContact, boolean emailInvoiceOnIssue) {}

    /** Sin nombres ni textos de la empresa. */
    @Override
    public String toString() {
        return "CompanySettingsBody[companyId=" + companyId + ", version=" + version + "]";
    }
}
