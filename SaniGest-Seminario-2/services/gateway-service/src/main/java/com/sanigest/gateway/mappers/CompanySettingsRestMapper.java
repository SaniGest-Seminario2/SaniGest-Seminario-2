package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CompanySettingsResponse;
import com.sanigest.contract.company.v1.DocumentSettings;
import com.sanigest.contract.company.v1.FinanceSettings;
import com.sanigest.contract.company.v1.FiscalSettings;
import com.sanigest.contract.company.v1.GeneralSettings;
import com.sanigest.contract.company.v1.InventorySettings;
import com.sanigest.contract.company.v1.UpdateCompanySettingsRequest;
import com.sanigest.gateway.dtos.CompanySettingsBody;
import com.sanigest.gateway.utils.RequestShape;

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

    public static UpdateCompanySettingsRequest toRequest(long companyId, Map<String, Object> json, RequestShape shape) {
        var body = new Json(shape, "");
        body.onlyAllowed(json, ROOT);
        var builder = UpdateCompanySettingsRequest.newBuilder()
            .setCompanyId(companyId)
            .setVersion(shape.requiredLong(json, "version"));

        var g = body.section(json, "general", GENERAL);
        if (g != null) {
            var s = new Json(shape, "general.");
            builder.setGeneral(GeneralSettings.newBuilder()
                .setLanguage(s.text(g, "language")).setTimezone(s.text(g, "timezone"))
                .setFiscalYearStartMonth(s.integer(g, "fiscalYearStartMonth"))
                .setQuantityDecimals(s.integer(g, "quantityDecimals")));
        }
        var f = body.section(json, "fiscal", FISCAL);
        if (f != null) {
            var s = new Json(shape, "fiscal.");
            builder.setFiscal(FiscalSettings.newBuilder()
                .setItbisRate(s.text(f, "itbisRate")).setInvoicingMode(s.text(f, "invoicingMode"))
                .addAllEnabledReceiptTypes(s.textList(f, "enabledReceiptTypes", MAX_RECEIPT_TYPES)));
        }
        var fin = body.section(json, "finance", FINANCE);
        if (fin != null) {
            var s = new Json(shape, "finance.");
            builder.setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(s.integer(fin, "defaultCreditTermDays")));
        }
        var i = body.section(json, "inventory", INVENTORY);
        if (i != null) {
            var s = new Json(shape, "inventory.");
            builder.setInventory(InventorySettings.newBuilder().setLowStockAlert(s.bool(i, "lowStockAlert"))
                // Optional: a client from before this field does not send it and stock never goes below zero.
                .setAllowNegativeStock(s.optionalBool(i, "allowNegativeStock"))
                .addAllExpiryAlertDays(s.integerList(i, "expiryAlertDays", MAX_ALERT_DAYS)));
        }
        var d = body.section(json, "documents", DOCUMENTS);
        if (d != null) {
            var s = new Json(shape, "documents.");
            builder.setDocuments(DocumentSettings.newBuilder()
                .setInvoiceDisplayName(s.optionalText(d, "invoiceDisplayName"))
                .setInvoiceFooter(s.optionalText(d, "invoiceFooter"))
                .setQuotePrefix(s.text(d, "quotePrefix")).setReceiptPrefix(s.text(d, "receiptPrefix"))
                .setShowContact(s.bool(d, "showContact"))
                // Optional: a client from before this field does not send it and sending stays turned off.
                .setEmailInvoiceOnIssue(s.optionalBool(d, "emailInvoiceOnIssue")));
        }
        return builder.build();
    }

    public static CompanySettingsBody settings(CompanySettingsResponse r) {
        var g = r.getGeneral();
        var f = r.getFiscal();
        var d = r.getDocuments();
        return new CompanySettingsBody(r.getCompanyId(), r.getVersion(),
            new CompanySettingsBody.General(g.getLanguage(), g.getTimezone(), g.getFiscalYearStartMonth(),
                g.getQuantityDecimals()),
            new CompanySettingsBody.Fiscal(f.getItbisRate(), f.getInvoicingMode(), List.copyOf(f.getEnabledReceiptTypesList())),
            new CompanySettingsBody.Finance(r.getFinance().getDefaultCreditTermDays()),
            new CompanySettingsBody.Inventory(r.getInventory().getLowStockAlert(), r.getInventory().getAllowNegativeStock(),
                List.copyOf(r.getInventory().getExpiryAlertDaysList())),
            new CompanySettingsBody.Documents(d.getInvoiceDisplayName(), d.getInvoiceFooter(), d.getQuotePrefix(),
                d.getReceiptPrefix(), d.getShowContact(), d.getEmailInvoiceOnIssue()),
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            blankToNull(r.getUpdatedBy()));
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Typed read of a JSON object with its section's prefix in the messages. */
    private record Json(RequestShape shape, String prefix) {

        Map<String, Object> section(Map<String, Object> json, String field, Set<String> allowed) {
            Object value = json.get(field);
            if (!(value instanceof Map<?, ?> map)) {
                shape.add(prefix + field + (value == null ? ": required" : ": mustBeObject"));
                return null;
            }
            @SuppressWarnings("unchecked")
            var section = (Map<String, Object>) map;
            new Json(shape, prefix + field + ".").onlyAllowed(section, allowed);
            return section;
        }

        void onlyAllowed(Map<String, Object> json, Set<String> allowed) {
            json.keySet().stream().filter(name -> !allowed.contains(name)).sorted()
                .forEach(name -> shape.add(prefix + (name.length() <= 40 ? name : name.substring(0, 40) + "…")
                    + ": fieldNotAllowed"));
        }

        /** Required text; it may be empty (the content rules belong to the service). */
        String text(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof String text) return text;
            shape.add(prefix + field + (value == null ? ": required" : ": mustBeText"));
            return "";
        }

        /** Optional text: absent or {@code null} ⇒ empty. */
        String optionalText(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value == null) return "";
            if (value instanceof String text) return text;
            shape.add(prefix + field + ": mustBeText");
            return "";
        }

        int integer(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if ((value instanceof Integer || value instanceof Long) && ((Number) value).longValue() == ((Number) value).intValue()) {
                return ((Number) value).intValue();
            }
            shape.add(prefix + field + (value == null ? ": required" : ": mustBeInteger"));
            return 0;
        }

        /** Absent = {@code false}; if present, it must be a boolean. */
        boolean optionalBool(Map<String, Object> json, String field) {
            return json.get(field) == null ? false : bool(json, field);
        }

        boolean bool(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof Boolean flag) return flag;
            shape.add(prefix + field + (value == null ? ": required" : ": mustBeBoolean"));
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
                shape.add(prefix + field + (value == null ? ": required"
                    : ": listOfUpTo(max=" + max + ")"));
                return List.of();
            }
            for (Object item : list) {
                if (!type.isInstance(item)) {
                    shape.add(prefix + field + (type == String.class ? ": itemsMustBeText" : ": mustBeInteger"));
                    return List.of();
                }
            }
            return list.stream().map(type::cast).toList();
        }
    }
}
