package com.sanigest.company.dtos;

import com.sanigest.company.enums.DateFormat;
import com.sanigest.company.enums.FiscalReceiptType;
import com.sanigest.company.enums.InventoryValuationMethod;
import com.sanigest.company.enums.InvoicingMode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Configuración de una empresa en sus 5 secciones, ya validada y normalizada: el dinero y la tasa con escala 2, los
 * comprobantes sin repetidos y en el orden del enum. Así dos valores iguales son {@code equals} y un guardado sin
 * cambios se detecta sin comparar campo a campo.
 */
public record CompanySettingsValues(General general, Fiscal fiscal, Finance finance, Inventory inventory,
        Documents documents) {

    public static final String DEFAULT_LANGUAGE = "es-DO";
    public static final String DEFAULT_TIMEZONE = "America/Santo_Domingo";

    public CompanySettingsValues {
        Objects.requireNonNull(general, "general");
        Objects.requireNonNull(fiscal, "fiscal");
        Objects.requireNonNull(finance, "finance");
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(documents, "documents");
    }

    public record General(String language, String timezone, int fiscalYearStartMonth, DateFormat dateFormat,
            int quantityDecimals) {}

    public record Fiscal(BigDecimal itbisRate, InvoicingMode invoicingMode, List<FiscalReceiptType> enabledReceiptTypes) {
        public Fiscal {
            itbisRate = scale2(itbisRate);
            enabledReceiptTypes = enabledReceiptTypes == null ? List.of()
                : enabledReceiptTypes.stream().distinct().sorted().toList();
        }
    }

    /** {@code openingDate} es una fecha de negocio (America/Santo_Domingo), sin hora. */
    public record Finance(LocalDate openingDate, BigDecimal openingCash, BigDecimal openingPettyCash,
            BigDecimal openingBank, BigDecimal openingCardsReceivable, int defaultCreditTermDays) {
        public Finance {
            openingCash = scale2(openingCash);
            openingPettyCash = scale2(openingPettyCash);
            openingBank = scale2(openingBank);
            openingCardsReceivable = scale2(openingCardsReceivable);
        }
    }

    public record Inventory(String mainWarehouseName, InventoryValuationMethod valuationMethod, boolean lowStockAlert,
            boolean blockSalesWithoutStock) {}

    /**
     * {@code invoiceDisplayName} vacío = se usa el nombre comercial. {@code emailInvoiceOnIssue}: Billing Service envía
     * la factura por correo al cliente (si tiene correo) al emitirla.
     */
    public record Documents(String invoiceDisplayName, String invoiceFooter, String quotePrefix, String receiptPrefix,
            boolean showLogo, boolean showContact, boolean emailInvoiceOnIssue) {}

    /**
     * Valores por defecto de una empresa que nunca guardó su configuración (los de la maqueta): ITBIS 18 %, ejercicio
     * desde enero, DD/MM/AAAA, 2 decimales, saldos en cero, crédito a 30 días, prefijos COT- y REC-.
     */
    public static CompanySettingsValues defaults(String companyName) {
        BigDecimal zero = BigDecimal.ZERO;
        return new CompanySettingsValues(
            new General(DEFAULT_LANGUAGE, DEFAULT_TIMEZONE, 1, DateFormat.DD_MM_YYYY, 2),
            new Fiscal(new BigDecimal("18"), InvoicingMode.UNSET, List.of()),
            new Finance(null, zero, zero, zero, zero, 30),
            new Inventory("Almacén general", InventoryValuationMethod.UNSET, true, true),
            new Documents(companyName == null ? "" : companyName, "Gracias por su compra.", "COT-", "REC-", true, true, false));
    }

    /** Escala 2 sin redondeo implícito: el validador ya rechazó más de 2 decimales. */
    private static BigDecimal scale2(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }
}
