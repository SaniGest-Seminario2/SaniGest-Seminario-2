package com.sanigest.company.mappers;

import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toTimestamp;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.dtos.CompanySettingsView;
import com.sanigest.company.dtos.UpdateCompanySettingsCommand;
import com.sanigest.company.enums.DateFormat;
import com.sanigest.company.enums.FiscalReceiptType;
import com.sanigest.company.enums.InventoryValuationMethod;
import com.sanigest.company.enums.InvoicingMode;
import com.sanigest.company.policy.CompanySettingsValidator;
import com.sanigest.contract.company.v1.CompanySettingsResponse;
import com.sanigest.contract.company.v1.DocumentSettings;
import com.sanigest.contract.company.v1.FinanceSettings;
import com.sanigest.contract.company.v1.FiscalSettings;
import com.sanigest.contract.company.v1.GeneralSettings;
import com.sanigest.contract.company.v1.InventorySettings;
import com.sanigest.contract.company.v1.UpdateCompanySettingsRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Traducción de la configuración entre Protobuf y el modelo interno. Convierte los textos (catálogos, dinero, fechas) y
 * aplica {@link CompanySettingsValidator}; acumula todos los problemas como {@code seccion.campo: mensaje} en un único
 * INVALID_ARGUMENT. Nunca repite en los mensajes los valores recibidos ni autoriza nada.
 * <p>
 * El dinero y la tasa de ITBIS se aceptan solo como texto decimal con hasta 2 decimales: más decimales es un error, no
 * se redondea en silencio.
 */
public final class CompanySettingsGrpcMapper {

    private static final Pattern MONEY = Pattern.compile("\\d{1,13}(\\.\\d{1,2})?");
    private static final Pattern RATE = Pattern.compile("\\d{1,3}(\\.\\d{1,2})?");
    private static final String MONEY_MESSAGE = "Debe ser un monto válido con hasta 2 decimales";
    private static final String NEGATIVE_MESSAGE = "No puede ser negativo";
    private static final String RATE_MESSAGE = "Debe estar entre 0 y 100, con hasta 2 decimales";
    private static final String REQUIRED = "Es obligatorio";

    private CompanySettingsGrpcMapper() {}

    public record Update(Long companyId, UpdateCompanySettingsCommand command) {}

    public static Update toUpdate(UpdateCompanySettingsRequest request) {
        var errors = new LinkedHashMap<String, String>();
        if (request.getCompanyId() <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        if (request.getVersion() < 0) {
            errors.put("version", "Debe ser un entero mayor o igual que 0");
        }
        for (var section : List.of(
                Map.entry("general", request.hasGeneral()), Map.entry("fiscal", request.hasFiscal()),
                Map.entry("finance", request.hasFinance()), Map.entry("inventory", request.hasInventory()),
                Map.entry("documents", request.hasDocuments()))) {
            if (!section.getValue()) errors.put(section.getKey(), REQUIRED);
        }
        if (!errors.isEmpty()) throw invalid(errors);

        var values = new CompanySettingsValues(general(request.getGeneral(), errors), fiscal(request.getFiscal(), errors),
            finance(request.getFinance(), errors), inventory(request.getInventory(), errors),
            documents(request.getDocuments()));
        CompanySettingsValidator.validate(values, errors);
        if (!errors.isEmpty()) throw invalid(errors);
        return new Update(request.getCompanyId(), new UpdateCompanySettingsCommand(request.getVersion(), values));
    }

    public static CompanySettingsResponse toResponse(CompanySettingsView view) {
        var v = view.values();
        var g = v.general();
        var f = v.fiscal();
        var fin = v.finance();
        var i = v.inventory();
        var d = v.documents();
        var builder = CompanySettingsResponse.newBuilder()
            .setCompanyId(view.companyId())
            .setVersion(view.version())
            .setGeneral(GeneralSettings.newBuilder().setLanguage(g.language()).setTimezone(g.timezone())
                .setFiscalYearStartMonth(g.fiscalYearStartMonth()).setDateFormat(g.dateFormat().pattern())
                .setQuantityDecimals(g.quantityDecimals()))
            .setFiscal(FiscalSettings.newBuilder().setItbisRate(f.itbisRate().toPlainString())
                .setInvoicingMode(f.invoicingMode().name())
                .addAllEnabledReceiptTypes(f.enabledReceiptTypes().stream().map(Enum::name).toList()))
            .setFinance(FinanceSettings.newBuilder()
                .setOpeningDate(fin.openingDate() == null ? "" : fin.openingDate().toString())
                .setOpeningCash(fin.openingCash().toPlainString())
                .setOpeningPettyCash(fin.openingPettyCash().toPlainString())
                .setOpeningBank(fin.openingBank().toPlainString())
                .setOpeningCardsReceivable(fin.openingCardsReceivable().toPlainString())
                .setDefaultCreditTermDays(fin.defaultCreditTermDays()))
            .setInventory(InventorySettings.newBuilder().setMainWarehouseName(i.mainWarehouseName())
                .setValuationMethod(i.valuationMethod().name()).setLowStockAlert(i.lowStockAlert())
                .setBlockSalesWithoutStock(i.blockSalesWithoutStock()))
            .setDocuments(DocumentSettings.newBuilder().setInvoiceDisplayName(d.invoiceDisplayName())
                .setInvoiceFooter(d.invoiceFooter()).setQuotePrefix(d.quotePrefix()).setReceiptPrefix(d.receiptPrefix())
                .setShowLogo(d.showLogo()).setShowContact(d.showContact())
                .setEmailInvoiceOnIssue(d.emailInvoiceOnIssue()))
            .setUpdatedBy(view.updatedBy() == null ? "" : view.updatedBy().toString());
        if (view.updatedAt() != null) {
            builder.setUpdatedAt(toTimestamp(view.updatedAt()));
        }
        return builder.build();
    }

    // ---------------------------------------------------------------- secciones

    private static CompanySettingsValues.General general(GeneralSettings g, Map<String, String> errors) {
        DateFormat format = DateFormat.fromPattern(g.getDateFormat()).orElse(null);
        if (format == null) {
            errors.put("general.dateFormat", "Valor no permitido. Valores: " + Arrays.stream(DateFormat.values())
                .map(DateFormat::pattern).collect(Collectors.joining(", ")));
        }
        return new CompanySettingsValues.General(g.getLanguage().strip(), g.getTimezone().strip(),
            g.getFiscalYearStartMonth(), format, g.getQuantityDecimals());
    }

    private static CompanySettingsValues.Fiscal fiscal(FiscalSettings f, Map<String, String> errors) {
        BigDecimal rate = null;
        String rawRate = f.getItbisRate().strip();
        if (RATE.matcher(rawRate).matches()) {
            rate = new BigDecimal(rawRate);
        } else {
            errors.put("fiscal.itbisRate", RATE_MESSAGE);
        }
        var mode = parse(InvoicingMode.class, f.getInvoicingMode(), "fiscal.invoicingMode", errors);
        var receipts = new ArrayList<FiscalReceiptType>();
        for (String raw : f.getEnabledReceiptTypesList()) {
            var type = parse(FiscalReceiptType.class, raw, "fiscal.enabledReceiptTypes", errors);
            if (type == null) break;
            if (receipts.contains(type)) {
                errors.putIfAbsent("fiscal.enabledReceiptTypes", "No repitas comprobantes");
                break;
            }
            receipts.add(type);
        }
        return new CompanySettingsValues.Fiscal(rate, mode, receipts);
    }

    private static CompanySettingsValues.Finance finance(FinanceSettings f, Map<String, String> errors) {
        LocalDate openingDate = null;
        if (!f.getOpeningDate().isBlank()) {
            try {
                openingDate = LocalDate.parse(f.getOpeningDate().strip());
            } catch (DateTimeParseException e) {
                errors.put("finance.openingDate", "Debe ser una fecha válida (AAAA-MM-DD)");
            }
        }
        return new CompanySettingsValues.Finance(openingDate,
            money(f.getOpeningCash(), "finance.openingCash", errors),
            money(f.getOpeningPettyCash(), "finance.openingPettyCash", errors),
            money(f.getOpeningBank(), "finance.openingBank", errors),
            money(f.getOpeningCardsReceivable(), "finance.openingCardsReceivable", errors),
            f.getDefaultCreditTermDays());
    }

    private static CompanySettingsValues.Inventory inventory(InventorySettings i, Map<String, String> errors) {
        return new CompanySettingsValues.Inventory(i.getMainWarehouseName().strip(),
            parse(InventoryValuationMethod.class, i.getValuationMethod(), "inventory.valuationMethod", errors),
            i.getLowStockAlert(), i.getBlockSalesWithoutStock());
    }

    private static CompanySettingsValues.Documents documents(DocumentSettings d) {
        return new CompanySettingsValues.Documents(d.getInvoiceDisplayName().strip(), d.getInvoiceFooter().strip(),
            d.getQuotePrefix().strip(), d.getReceiptPrefix().strip(), d.getShowLogo(), d.getShowContact(),
            d.getEmailInvoiceOnIssue());
    }

    // ---------------------------------------------------------------- conversiones

    private static BigDecimal money(String raw, String field, Map<String, String> errors) {
        String value = raw.strip();
        if (value.startsWith("-")) {
            errors.put(field, NEGATIVE_MESSAGE);
            return null;
        }
        if (!MONEY.matcher(value).matches()) {
            errors.put(field, value.isEmpty() ? REQUIRED : MONEY_MESSAGE);
            return null;
        }
        return new BigDecimal(value);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, String field, Map<String, String> errors) {
        String value = raw.strip();
        if (value.isEmpty()) {
            errors.putIfAbsent(field, REQUIRED);
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            errors.putIfAbsent(field, "Valor no permitido. Valores: " + Arrays.stream(type.getEnumConstants())
                .map(Enum::name).collect(Collectors.joining(", ")));
            return null;
        }
    }

    private static ServiceException invalid(Map<String, String> errors) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
            .map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")));
    }
}
