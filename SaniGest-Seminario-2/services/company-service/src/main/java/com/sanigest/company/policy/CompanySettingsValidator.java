package com.sanigest.company.policy;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.validation.Languages;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rules of the company settings (docs/company-settings.md). No infrastructure dependencies. It adds each problem as
 * {@code seccion.campo → mensaje}; a null value was already reported when converting it (invalid enum or number) and
 * is skipped here. The messages never repeat the received value.
 */
public final class CompanySettingsValidator {

    public static final List<String> LANGUAGES = Languages.SUPPORTED;
    public static final Set<String> TIMEZONES = Set.of(CompanySettingsValues.DEFAULT_TIMEZONE);
    public static final Set<Integer> FISCAL_YEAR_START_MONTHS = Set.of(1, 4, 7, 10);
    public static final int MAX_QUANTITY_DECIMALS = 4;
    public static final int MIN_CREDIT_TERM_DAYS = 1;
    public static final int MAX_CREDIT_TERM_DAYS = 365;
    public static final int MAX_EXPIRY_ALERTS = 5;
    public static final int MAX_EXPIRY_ALERT_DAYS = 365;
    /** The ITBIS rates the DGII accepts. */
    public static final List<BigDecimal> ITBIS_RATES =
        List.of(new BigDecimal("18"), new BigDecimal("16"), BigDecimal.ZERO);
    public static final String ITBIS_RATE_MESSAGE = "itbisRate";
    public static final int MAX_INVOICE_DISPLAY_NAME = 150;
    public static final int MAX_INVOICE_FOOTER = 300;
    public static final int MAX_PREFIX = 10;
    public static final Pattern PREFIX = Pattern.compile("[A-Z0-9-]+");

    static final String REQUIRED = "required";

    private CompanySettingsValidator() {}

    public static void validate(CompanySettingsValues values, Map<String, String> errors) {
        var g = values.general();
        if (g.language() != null && !LANGUAGES.contains(g.language())) {
            errors.putIfAbsent("general.language", "languageNotSupported(values=" + String.join(", ", LANGUAGES) + ")");
        }
        if (g.timezone() != null && !TIMEZONES.contains(g.timezone())) {
            errors.putIfAbsent("general.timezone", "timezoneNotSupported(values=" + String.join(", ", TIMEZONES) + ")");
        }
        if (!FISCAL_YEAR_START_MONTHS.contains(g.fiscalYearStartMonth())) {
            errors.putIfAbsent("general.fiscalYearStartMonth", "fiscalYearStart");
        }
        if (g.quantityDecimals() < 0 || g.quantityDecimals() > MAX_QUANTITY_DECIMALS) {
            errors.putIfAbsent("general.quantityDecimals", "between(min=0|max=" + MAX_QUANTITY_DECIMALS + ")");
        }

        var f = values.fiscal();
        if (f.itbisRate() != null && ITBIS_RATES.stream().noneMatch(r -> r.compareTo(f.itbisRate()) == 0)) {
            errors.putIfAbsent("fiscal.itbisRate", ITBIS_RATE_MESSAGE);
        }

        var fin = values.finance();
        if (fin.defaultCreditTermDays() < MIN_CREDIT_TERM_DAYS || fin.defaultCreditTermDays() > MAX_CREDIT_TERM_DAYS) {
            errors.putIfAbsent("finance.defaultCreditTermDays", "wholeNumberBetween(min=1|max=365)");
        }

        var alertDays = values.inventory().expiryAlertDays();
        if (alertDays.size() > MAX_EXPIRY_ALERTS || alertDays.stream().anyMatch(n -> n < 1 || n > MAX_EXPIRY_ALERT_DAYS)) {
            errors.putIfAbsent("inventory.expiryAlertDays",
                "alertDays(count=" + MAX_EXPIRY_ALERTS + "|max=" + MAX_EXPIRY_ALERT_DAYS + ")");
        }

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
            errors.putIfAbsent(field, "maxCharacters(max=" + max + ")");
        }
    }

    private static void prefix(Map<String, String> errors, String field, String value) {
        if (value == null || value.isEmpty()) {
            errors.putIfAbsent(field, REQUIRED);
        } else if (value.length() > MAX_PREFIX) {
            errors.putIfAbsent(field, "maxCharacters(max=" + MAX_PREFIX + ")");
        } else if (!PREFIX.matcher(value).matches()) {
            errors.putIfAbsent(field, "invalidPrefix");
        }
    }
}
