package com.sanigest.company.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.dtos.CompanySettingsValues;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CompanySettingsValidatorTest {

    private static Map<String, String> errorsOf(CompanySettingsValues values) {
        var errors = new LinkedHashMap<String, String>();
        CompanySettingsValidator.validate(values, errors);
        return errors;
    }

    @Test
    void defaultsAreValidAndNormalized() {
        var defaults = CompanySettingsValues.defaults("Ferretería Sol", "DO");
        assertEquals(Map.of(), errorsOf(defaults));
        assertEquals("18.00", defaults.fiscal().itbisRate().toPlainString());
        assertEquals("Ferretería Sol", defaults.documents().invoiceDisplayName());
        assertEquals("Gracias por su compra.", defaults.documents().invoiceFooter());
        assertEquals("Thank you for your purchase.", CompanySettingsValues.defaults("Sun", "US").documents().invoiceFooter());
    }

    @ParameterizedTest
    @CsvSource({"0, true", "16, true", "18.00, true", "18.5, false", "100, false", "-0.01, false"})
    void itbisRateIsOneOfTheDgiiRates(String rate, boolean valid) {
        var d = CompanySettingsValues.defaults("", "DO");
        var values = new CompanySettingsValues(d.general(),
            new CompanySettingsValues.Fiscal(new BigDecimal(rate), d.fiscal().invoicingMode(), d.fiscal().enabledReceiptTypes()),
            d.finance(), d.inventory(), d.documents());
        assertEquals(valid, !errorsOf(values).containsKey("fiscal.itbisRate"));
    }

    @ParameterizedTest
    @CsvSource({"1, 0, 1, true", "10, 4, 365, true", "2, 2, 30, false", "1, 5, 30, false", "1, 2, 0, false", "1, 2, 366, false"})
    void rangesOfMonthsDecimalsAndCreditTerm(int month, int decimals, int days, boolean valid) {
        var d = CompanySettingsValues.defaults("", "DO");
        var g = d.general();
        var values = new CompanySettingsValues(
            new CompanySettingsValues.General(g.language(), g.timezone(), month, decimals), d.fiscal(),
            new CompanySettingsValues.Finance(days),
            d.inventory(), d.documents());
        assertEquals(valid, errorsOf(values).isEmpty(), () -> errorsOf(values).toString());
    }

    @ParameterizedTest
    @CsvSource(value = {"COT-|", "R1|", "cot|invalidPrefix", "|required",
        "ABCDEFGHIJK|maxCharacters(max=10)"}, delimiter = '|')
    void prefixes(String prefix, String message) {
        var d = CompanySettingsValues.defaults("", "DO").documents();
        var base = CompanySettingsValues.defaults("", "DO");
        var values = new CompanySettingsValues(base.general(), base.fiscal(), base.finance(), base.inventory(),
            new CompanySettingsValues.Documents(d.invoiceDisplayName(), d.invoiceFooter(), prefix == null ? "" : prefix,
                d.receiptPrefix(), d.showContact(), d.emailInvoiceOnIssue()));
        assertEquals(message, errorsOf(values).get("documents.quotePrefix"));
    }

    @Test
    void theCompanyEmailsCanBeInEnglish() {
        var d = CompanySettingsValues.defaults("", "DO");
        var g = d.general();
        assertTrue(errorsOf(new CompanySettingsValues(
            new CompanySettingsValues.General("en-US", g.timezone(), g.fiscalYearStartMonth(), g.quantityDecimals()),
            d.fiscal(), d.finance(), d.inventory(), d.documents())).isEmpty());
    }

    @Test
    void unsupportedLanguageAndTimezoneAreRejected() {
        var d = CompanySettingsValues.defaults("", "DO");
        var g = d.general();
        var values = new CompanySettingsValues(
            new CompanySettingsValues.General("fr-FR", "UTC", g.fiscalYearStartMonth(), g.quantityDecimals()),
            d.fiscal(), d.finance(), d.inventory(), d.documents());
        var errors = errorsOf(values);
        assertEquals("languageNotSupported(values=es-DO, en-US)", errors.get("general.language"));
        assertTrue(errors.containsKey("general.timezone"));
    }
}
