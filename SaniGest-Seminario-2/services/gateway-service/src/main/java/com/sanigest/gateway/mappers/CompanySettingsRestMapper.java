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
 * Configuración de empresa entre JSON y Protobuf. Solo valida la <b>forma</b> del cuerpo (secciones presentes, tipos
 * JSON, propiedades permitidas): rangos, catálogos y formatos los valida Company Service y responde 400 con las rutas
 * anidadas ({@code finance.openingCash: ...}). Los problemas de forma usan las mismas rutas.
 * <p>
 * El dinero y la tasa de ITBIS deben llegar como texto: un número JSON se rechaza, porque pasarlo a {@code double}
 * podría alterar el monto.
 */
public final class CompanySettingsRestMapper {

    static final Set<String> ROOT = Set.of("version", "general", "fiscal", "finance", "inventory", "documents");
    static final Set<String> GENERAL = Set.of("language", "timezone", "fiscalYearStartMonth", "dateFormat", "quantityDecimals");
    static final Set<String> FISCAL = Set.of("itbisRate", "invoicingMode", "enabledReceiptTypes");
    static final Set<String> FINANCE = Set.of("openingDate", "openingCash", "openingPettyCash", "openingBank",
        "openingCardsReceivable", "defaultCreditTermDays");
    static final Set<String> INVENTORY = Set.of("mainWarehouseName", "valuationMethod", "lowStockAlert",
        "blockSalesWithoutStock");
    static final Set<String> DOCUMENTS = Set.of("invoiceDisplayName", "invoiceFooter", "quotePrefix", "receiptPrefix",
        "showLogo", "showContact", "emailInvoiceOnIssue");
    static final int MAX_RECEIPT_TYPES = 10;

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
                .setDateFormat(s.text(g, "dateFormat"))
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
            builder.setFinance(FinanceSettings.newBuilder()
                .setOpeningDate(s.optionalText(fin, "openingDate"))
                .setOpeningCash(s.text(fin, "openingCash")).setOpeningPettyCash(s.text(fin, "openingPettyCash"))
                .setOpeningBank(s.text(fin, "openingBank"))
                .setOpeningCardsReceivable(s.text(fin, "openingCardsReceivable"))
                .setDefaultCreditTermDays(s.integer(fin, "defaultCreditTermDays")));
        }
        var i = body.section(json, "inventory", INVENTORY);
        if (i != null) {
            var s = new Json(shape, "inventory.");
            builder.setInventory(InventorySettings.newBuilder()
                .setMainWarehouseName(s.text(i, "mainWarehouseName")).setValuationMethod(s.text(i, "valuationMethod"))
                .setLowStockAlert(s.bool(i, "lowStockAlert")).setBlockSalesWithoutStock(s.bool(i, "blockSalesWithoutStock")));
        }
        var d = body.section(json, "documents", DOCUMENTS);
        if (d != null) {
            var s = new Json(shape, "documents.");
            builder.setDocuments(DocumentSettings.newBuilder()
                .setInvoiceDisplayName(s.optionalText(d, "invoiceDisplayName"))
                .setInvoiceFooter(s.optionalText(d, "invoiceFooter"))
                .setQuotePrefix(s.text(d, "quotePrefix")).setReceiptPrefix(s.text(d, "receiptPrefix"))
                .setShowLogo(s.bool(d, "showLogo")).setShowContact(s.bool(d, "showContact"))
                // Opcional: un cliente anterior a este campo no lo envía y el envío queda desactivado.
                .setEmailInvoiceOnIssue(s.optionalBool(d, "emailInvoiceOnIssue")));
        }
        return builder.build();
    }

    public static CompanySettingsBody settings(CompanySettingsResponse r) {
        var g = r.getGeneral();
        var f = r.getFiscal();
        var fin = r.getFinance();
        var i = r.getInventory();
        var d = r.getDocuments();
        return new CompanySettingsBody(r.getCompanyId(), r.getVersion(),
            new CompanySettingsBody.General(g.getLanguage(), g.getTimezone(), g.getFiscalYearStartMonth(),
                g.getDateFormat(), g.getQuantityDecimals()),
            new CompanySettingsBody.Fiscal(f.getItbisRate(), f.getInvoicingMode(), List.copyOf(f.getEnabledReceiptTypesList())),
            new CompanySettingsBody.Finance(blankToNull(fin.getOpeningDate()), fin.getOpeningCash(),
                fin.getOpeningPettyCash(), fin.getOpeningBank(), fin.getOpeningCardsReceivable(),
                fin.getDefaultCreditTermDays()),
            new CompanySettingsBody.Inventory(i.getMainWarehouseName(), i.getValuationMethod(), i.getLowStockAlert(),
                i.getBlockSalesWithoutStock()),
            new CompanySettingsBody.Documents(d.getInvoiceDisplayName(), d.getInvoiceFooter(), d.getQuotePrefix(),
                d.getReceiptPrefix(), d.getShowLogo(), d.getShowContact(), d.getEmailInvoiceOnIssue()),
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            blankToNull(r.getUpdatedBy()));
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Lectura tipada de un objeto JSON con el prefijo de su sección en los mensajes. */
    private record Json(RequestShape shape, String prefix) {

        Map<String, Object> section(Map<String, Object> json, String field, Set<String> allowed) {
            Object value = json.get(field);
            if (!(value instanceof Map<?, ?> map)) {
                shape.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser un objeto"));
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
                    + ": campo no permitido"));
        }

        /** Texto obligatorio; puede ser vacío (las reglas de contenido son del servicio). */
        String text(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof String text) return text;
            shape.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser texto"));
            return "";
        }

        /** Texto opcional: ausente o {@code null} ⇒ vacío. */
        String optionalText(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value == null) return "";
            if (value instanceof String text) return text;
            shape.add(prefix + field + ": Debe ser texto");
            return "";
        }

        int integer(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if ((value instanceof Integer || value instanceof Long) && ((Number) value).longValue() == ((Number) value).intValue()) {
                return ((Number) value).intValue();
            }
            shape.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser un número entero"));
            return 0;
        }

        /** Ausente = {@code false}; presente, debe ser booleano. */
        boolean optionalBool(Map<String, Object> json, String field) {
            return json.get(field) == null ? false : bool(json, field);
        }

        boolean bool(Map<String, Object> json, String field) {
            Object value = json.get(field);
            if (value instanceof Boolean flag) return flag;
            shape.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser verdadero o falso"));
            return false;
        }

        /** Lista de textos, posiblemente vacía. */
        List<String> textList(Map<String, Object> json, String field, int max) {
            Object value = json.get(field);
            if (!(value instanceof List<?> list) || list.size() > max) {
                shape.add(prefix + field + (value == null ? ": Es obligatorio"
                    : ": Debe ser una lista de hasta " + max + " elementos"));
                return List.of();
            }
            for (Object item : list) {
                if (!(item instanceof String)) {
                    shape.add(prefix + field + ": Cada elemento debe ser texto");
                    return List.of();
                }
            }
            return list.stream().map(String.class::cast).toList();
        }
    }
}
