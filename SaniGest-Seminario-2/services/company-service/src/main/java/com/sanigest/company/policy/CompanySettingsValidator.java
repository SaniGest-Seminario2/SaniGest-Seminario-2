package com.sanigest.company.policy;

import com.sanigest.company.dtos.CompanySettingsValues;

import java.math.BigDecimal;
import java.util.List;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reglas de la configuración de empresa (docs/company-settings.md). Sin dependencias de infraestructura. Agrega cada
 * problema como {@code seccion.campo → mensaje}; un valor nulo ya se informó al convertirlo (enum o número inválido) y
 * aquí se omite. Los mensajes nunca repiten el valor recibido.
 */
public final class CompanySettingsValidator {

    public static final Set<String> LANGUAGES = Set.of(CompanySettingsValues.DEFAULT_LANGUAGE);
    public static final Set<String> TIMEZONES = Set.of(CompanySettingsValues.DEFAULT_TIMEZONE);
    public static final Set<Integer> FISCAL_YEAR_START_MONTHS = Set.of(1, 4, 7, 10);
    public static final int MAX_QUANTITY_DECIMALS = 4;
    public static final int MIN_CREDIT_TERM_DAYS = 1;
    public static final int MAX_CREDIT_TERM_DAYS = 365;
    /** Las tasas de ITBIS que admite la DGII. */
    public static final List<BigDecimal> ITBIS_RATES =
        List.of(new BigDecimal("18"), new BigDecimal("16"), BigDecimal.ZERO);
    public static final String ITBIS_RATE_MESSAGE = "Debe ser 18, 16 o 0";
    public static final int MAX_WAREHOUSE_NAME = 100;
    public static final int MAX_INVOICE_DISPLAY_NAME = 150;
    public static final int MAX_INVOICE_FOOTER = 300;
    public static final int MAX_PREFIX = 10;
    public static final Pattern PREFIX = Pattern.compile("[A-Z0-9-]+");

    static final String REQUIRED = "Es obligatorio";

    private CompanySettingsValidator() {}

    public static void validate(CompanySettingsValues values, Map<String, String> errors) {
        var g = values.general();
        if (g.language() != null && !LANGUAGES.contains(g.language())) {
            errors.putIfAbsent("general.language", "Idioma no soportado. Valores: " + String.join(", ", LANGUAGES));
        }
        if (g.timezone() != null && !TIMEZONES.contains(g.timezone())) {
            errors.putIfAbsent("general.timezone", "Zona horaria no soportada. Valores: " + String.join(", ", TIMEZONES));
        }
        if (!FISCAL_YEAR_START_MONTHS.contains(g.fiscalYearStartMonth())) {
            errors.putIfAbsent("general.fiscalYearStartMonth", "Debe ser 1, 4, 7 o 10");
        }
        if (g.quantityDecimals() < 0 || g.quantityDecimals() > MAX_QUANTITY_DECIMALS) {
            errors.putIfAbsent("general.quantityDecimals", "Debe estar entre 0 y " + MAX_QUANTITY_DECIMALS);
        }

        var f = values.fiscal();
        if (f.itbisRate() != null && ITBIS_RATES.stream().noneMatch(r -> r.compareTo(f.itbisRate()) == 0)) {
            errors.putIfAbsent("fiscal.itbisRate", ITBIS_RATE_MESSAGE);
        }

        var fin = values.finance();
        if (fin.defaultCreditTermDays() < MIN_CREDIT_TERM_DAYS || fin.defaultCreditTermDays() > MAX_CREDIT_TERM_DAYS) {
            errors.putIfAbsent("finance.defaultCreditTermDays", "Debe ser un número entero entre 1 y 365");
        }

        var i = values.inventory();
        text(errors, "inventory.mainWarehouseName", i.mainWarehouseName(), true, MAX_WAREHOUSE_NAME);

        var d = values.documents();
        text(errors, "documents.invoiceDisplayName", d.invoiceDisplayName(), false, MAX_INVOICE_DISPLAY_NAME);
        text(errors, "documents.invoiceFooter", d.invoiceFooter(), false, MAX_INVOICE_FOOTER);
        prefix(errors, "documents.quotePrefix", d.quotePrefix());
        prefix(errors, "documents.receiptPrefix", d.receiptPrefix());
    }

    private static void text(Map<String, String> errors, String field, String value, boolean required, int max) {
        if (value == null || (required && value.isBlank())) {
            errors.putIfAbsent(field, REQUIRED);
        } else if (value.length() > max) {
            errors.putIfAbsent(field, "Debe tener como máximo " + max + " caracteres");
        }
    }

    private static void prefix(Map<String, String> errors, String field, String value) {
        if (value == null || value.isEmpty()) {
            errors.putIfAbsent(field, REQUIRED);
        } else if (value.length() > MAX_PREFIX) {
            errors.putIfAbsent(field, "Debe tener como máximo " + MAX_PREFIX + " caracteres");
        } else if (!PREFIX.matcher(value).matches()) {
            errors.putIfAbsent(field, "Solo letras mayúsculas, números y guion");
        }
    }
}
