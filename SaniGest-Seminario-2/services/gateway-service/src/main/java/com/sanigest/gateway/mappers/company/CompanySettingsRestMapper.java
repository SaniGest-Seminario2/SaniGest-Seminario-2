package com.sanigest.gateway.mappers.company;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CompanySettingsResponse;
import com.sanigest.contract.company.v1.DocumentSettings;
import com.sanigest.contract.company.v1.FinanceSettings;
import com.sanigest.contract.company.v1.FiscalSettings;
import com.sanigest.contract.company.v1.GeneralSettings;
import com.sanigest.contract.company.v1.InventorySettings;
import com.sanigest.contract.company.v1.UpdateCompanySettingsRequest;
import com.sanigest.gateway.dtos.company.CompanySettingsBody;
import com.sanigest.gateway.utils.validator.RequestValidator;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Company settings between JSON and Protobuf. It only validates the <b>form</b> of the body (sections present, JSON
 * types, allowed properties): Company Service validates ranges, catalogs and formats and answers 400 with the nested
 * paths ({@code finance.defaultCreditTermDays: ...}). The form problems use the same paths.
 * <p>
 * The ITBIS rate must arrive as text: a JSON number is rejected, because converting it to {@code double} could alter
 * it.
 */
public final class CompanySettingsRestMapper {

    static final Set<String> ROOT = Set.of("version", "general", "fiscal", "finance", "inventory", "documents");
    static final Set<String> GENERAL = Set.of("language", "timezone", "fiscalYearStartMonth", "quantityDecimals");
    static final Set<String> FISCAL = Set.of("itbisRate", "invoicingMode", "enabledReceiptTypes");
    static final Set<String> FINANCE = Set.of("defaultCreditTermDays");
    static final Set<String> INVENTORY = Set.of("lowStockAlert", "allowNegativeStock", "expiryAlertDays");
    static final Set<String> DOCUMENTS = Set.of("invoiceDisplayName", "invoiceFooter", "quotePrefix", "receiptPrefix",
        "showContact", "emailInvoiceOnIssue");
    static final int MAX_RECEIPT_TYPES = 10;
    static final int MAX_ALERT_DAYS = 10;

    private CompanySettingsRestMapper() {}

    public static UpdateCompanySettingsRequest toRequest(long companyId, Map<String, Object> json,
        RequestValidator validator) {
        var body = new SectionReader(validator, "");
        body.onlyAllowed(json, ROOT);
        var builder = UpdateCompanySettingsRequest.newBuilder()
            .setCompanyId(companyId)
            .setVersion(validator.requiredLong(json, "version"));

        var general = body.readSection(json, "general", GENERAL);
        if (general != null) {
            var sectionReader = new SectionReader(validator, "general.");
            builder.setGeneral(GeneralSettings.newBuilder()
                .setLanguage(sectionReader.readText(general, "language"))
                .setTimezone(sectionReader.readText(general, "timezone"))
                .setFiscalYearStartMonth(sectionReader.readInteger(general, "fiscalYearStartMonth"))
                .setQuantityDecimals(sectionReader.readInteger(general, "quantityDecimals")));
        }
        var fiscal = body.readSection(json, "fiscal", FISCAL);
        if (fiscal != null) {
            var sectionReader = new SectionReader(validator, "fiscal.");
            builder.setFiscal(FiscalSettings.newBuilder()
                .setItbisRate(sectionReader.readText(fiscal, "itbisRate"))
                .setInvoicingMode(sectionReader.readText(fiscal, "invoicingMode"))
                .addAllEnabledReceiptTypes(sectionReader.textList(fiscal, "enabledReceiptTypes", MAX_RECEIPT_TYPES)));
        }
        var finance = body.readSection(json, "finance", FINANCE);
        if (finance != null) {
            var sectionReader = new SectionReader(validator, "finance.");
            builder.setFinance(FinanceSettings.newBuilder()
                .setDefaultCreditTermDays(sectionReader.readInteger(finance, "defaultCreditTermDays")));
        }
        var inventory = body.readSection(json, "inventory", INVENTORY);
        if (inventory != null) {
            var sectionReader = new SectionReader(validator, "inventory.");
            builder.setInventory(InventorySettings.newBuilder()
                .setLowStockAlert(sectionReader.readBoolean(inventory, "lowStockAlert"))
                // Optional: a client from before this field does not send it and stock never goes below zero.
                .setAllowNegativeStock(sectionReader.optionalBool(inventory, "allowNegativeStock"))
                .addAllExpiryAlertDays(sectionReader.integerList(inventory, "expiryAlertDays", MAX_ALERT_DAYS)));
        }
        var documents = body.readSection(json, "documents", DOCUMENTS);
        if (documents != null) {
            var sectionReader = new SectionReader(validator, "documents.");
            builder.setDocuments(DocumentSettings.newBuilder()
                .setInvoiceDisplayName(sectionReader.optionalText(documents, "invoiceDisplayName"))
                .setInvoiceFooter(sectionReader.optionalText(documents, "invoiceFooter"))
                .setQuotePrefix(sectionReader.readText(documents, "quotePrefix"))
                .setReceiptPrefix(sectionReader.readText(documents, "receiptPrefix"))
                .setShowContact(sectionReader.readBoolean(documents, "showContact"))
                // Optional: a client from before this field does not send it and sending stays turned off.
                .setEmailInvoiceOnIssue(sectionReader.optionalBool(documents, "emailInvoiceOnIssue")));
        }
        return builder.build();
    }

    public static CompanySettingsBody toSettings(CompanySettingsResponse response) {
        var generalSettings = response.getGeneral();
        var fiscalSettings = response.getFiscal();
        var documentSettings = response.getDocuments();
        return new CompanySettingsBody(response.getCompanyId(), response.getVersion(),
            new CompanySettingsBody.General(generalSettings.getLanguage(), generalSettings.getTimezone(),
                generalSettings.getFiscalYearStartMonth(),
                generalSettings.getQuantityDecimals()),
            new CompanySettingsBody.Fiscal(fiscalSettings.getItbisRate(), fiscalSettings.getInvoicingMode(),
                List.copyOf(fiscalSettings.getEnabledReceiptTypesList())),
            new CompanySettingsBody.Finance(response.getFinance().getDefaultCreditTermDays()),
            new CompanySettingsBody.Inventory(response.getInventory().getLowStockAlert(),
                response.getInventory().getAllowNegativeStock(),
                List.copyOf(response.getInventory().getExpiryAlertDaysList())),
            new CompanySettingsBody.Documents(documentSettings.getInvoiceDisplayName(),
                documentSettings.getInvoiceFooter(), documentSettings.getQuotePrefix(),
                documentSettings.getReceiptPrefix(), documentSettings.getShowContact(),
                documentSettings.getEmailInvoiceOnIssue()),
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null,
            blankToNull(response.getUpdatedBy()));
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Typed read of a JSON object with its section's prefix in the messages. */
    private record SectionReader(RequestValidator validator, String prefix) {

        Map<String, Object> readSection(Map<String, Object> json, String field, Set<String> allowed) {
            Object value = json.get(field);
            if (!(value instanceof Map<?, ?> map)) {
                validator.add(prefix + field + (value == null ? ": required" : ": mustBeObject"));
                return null;
            }
            @SuppressWarnings("unchecked")
            var section = (Map<String, Object>) map;
            new SectionReader(validator, prefix + field + ".").onlyAllowed(section, allowed);
            return section;
        }

        void onlyAllowed(Map<String, Object> json, Set<String> allowed) {
            json.keySet().stream().filter(name -> !allowed.contains(name)).sorted()
                .forEach(name -> validator.add(prefix + (name.length() <= 40 ? name : name.substring(0, 40) + "…")
                    + ": fieldNotAllowed"));
        }

        /** Required text; it may be empty (the content rules belong to the service). */
        String readText(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof String text) return text;
            validator.add(prefix + field + (value == null ? ": required" : ": mustBeText"));
            return "";
        }

        /** Optional text: absent or {@code null} ⇒ empty. */
        String optionalText(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value == null) return "";
            if (value instanceof String text) return text;
            validator.add(prefix + field + ": mustBeText");
            return "";
        }

        int readInteger(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if ((value instanceof Integer || value instanceof Long) && ((Number) value).longValue() == ((Number) value).intValue()) {
                return ((Number) value).intValue();
            }
            validator.add(prefix + field + (value == null ? ": required" : ": mustBeInteger"));
            return 0;
        }

        /** Absent = {@code false}; if present, it must be a boolean. */
        boolean optionalBool(Map<String, Object> json, String field) {
            return json.get(field) == null ? false : readBoolean(json, field);
        }

        boolean readBoolean(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof Boolean flag) return flag;
            validator.add(prefix + field + (value == null ? ": required" : ": mustBeBoolean"));
            return false;
        }

        /** List of texts, possibly empty. */
        List<String> textList(Map<String, Object> json, String field, int max) {
            return list(json, field, max, String.class);
        }

        /** List of whole numbers, possibly empty. */
        List<Integer> integerList(Map<String, Object> json, String field, int max) {
            return list(json, field, max, Integer.class);
        }

        private <T> List<T> list(Map<String, Object> json, String field, int max, Class<T> type) {
            Object value = json.get(field);
            if (!(value instanceof List<?> list) || list.size() > max) {
                validator.add(prefix + field + (value == null ? ": required"
                    : ": listOfUpTo(max=" + max + ")"));
                return List.of();
            }
            for (Object item : list) {
                if (!type.isInstance(item)) {
                    validator.add(prefix + field + (type == String.class ? ": itemsMustBeText" : ": mustBeInteger"));
                    return List.of();
                }
            }
            return list.stream().map(type::cast).toList();
        }
    }
}
