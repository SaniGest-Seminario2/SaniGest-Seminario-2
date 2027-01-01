package com.sanigest.company.utils.validator;

import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.validation.utils.text.Languages;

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
        var general = values.general();
        if (general.language() != null && !LANGUAGES.contains(general.language())) {
            errors.putIfAbsent("general.language", "languageNotSupported(values=" + String.join(", ", LANGUAGES) + ")");
        }
        if (general.timezone() != null && !TIMEZONES.contains(general.timezone())) {
            errors.putIfAbsent("general.timezone", "timezoneNotSupported(values=" + String.join(", ", TIMEZONES) + ")");
        }
        if (!FISCAL_YEAR_START_MONTHS.contains(general.fiscalYearStartMonth())) {
            errors.putIfAbsent("general.fiscalYearStartMonth", "fiscalYearStart");
        }
        if (general.quantityDecimals() < 0 || general.quantityDecimals() > MAX_QUANTITY_DECIMALS) {
            errors.putIfAbsent("general.quantityDecimals", "between(min=0|max=" + MAX_QUANTITY_DECIMALS + ")");
        }

        var fiscal = values.fiscal();
        if (fiscal.itbisRate() != null && ITBIS_RATES.stream()
            .noneMatch(allowedRate -> allowedRate.compareTo(fiscal.itbisRate()) == 0)) {
            errors.putIfAbsent("fiscal.itbisRate", ITBIS_RATE_MESSAGE);
        }

        var finance = values.finance();
        if (finance.defaultCreditTermDays() < MIN_CREDIT_TERM_DAYS
            || finance.defaultCreditTermDays() > MAX_CREDIT_TERM_DAYS) {
            errors.putIfAbsent("finance.defaultCreditTermDays", "wholeNumberBetween(min=1|max=365)");
        }

        var alertDays = values.inventory().expiryAlertDays();
        if (alertDays.size() > MAX_EXPIRY_ALERTS || alertDays.stream()
            .anyMatch(days -> days < 1 || days > MAX_EXPIRY_ALERT_DAYS)) {
            errors.putIfAbsent("inventory.expiryAlertDays",
                "alertDays(count=" + MAX_EXPIRY_ALERTS + "|max=" + MAX_EXPIRY_ALERT_DAYS + ")");
        }

        var documents = values.documents();
        validateText(errors, "documents.invoiceDisplayName", documents.invoiceDisplayName(), false,
            MAX_INVOICE_DISPLAY_NAME);
        validateText(errors, "documents.invoiceFooter", documents.invoiceFooter(), false, MAX_INVOICE_FOOTER);
        validatePrefix(errors, "documents.quotePrefix", documents.quotePrefix());
        validatePrefix(errors, "documents.receiptPrefix", documents.receiptPrefix());
    }

    private static void validateText(Map<String, String> errors, String field, String value, boolean required,
        int max) {
        if (value == null || (required && value.isBlank())) {
            errors.putIfAbsent(field, REQUIRED);
        } else if (value.length() > max) {
            errors.putIfAbsent(field, "maxCharacters(max=" + max + ")");
        }
    }

    private static void validatePrefix(Map<String, String> errors, String field, String value) {
        if (value == null || value.isEmpty()) {
            errors.putIfAbsent(field, REQUIRED);
        } else if (value.length() > MAX_PREFIX) {
            errors.putIfAbsent(field, "maxCharacters(max=" + MAX_PREFIX + ")");
        } else if (!PREFIX.matcher(value).matches()) {
            errors.putIfAbsent(field, "invalidPrefix");
        }
    }
}
