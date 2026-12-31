package com.sanigest.company.mappers;

import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toTimestamp;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.dtos.CompanySettingsView;
import com.sanigest.company.dtos.UpdateCompanySettingsCommand;
import com.sanigest.company.enums.FiscalReceiptType;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Translation of the settings between Protobuf and the internal model. It converts the texts (catalogs, rate) and
 * applies {@link CompanySettingsValidator}; it accumulates all the problems as {@code seccion.campo: mensaje} in a
 * single INVALID_ARGUMENT. It never repeats the received values in the messages or authorizes anything.
 * <p>
 * The ITBIS rate is only accepted as decimal text with up to 2 decimals: more decimals is an error, it is not silently
 * rounded.
 */
public final class CompanySettingsGrpcMapper {

    private static final Pattern RATE = Pattern.compile("\\d{1,3}(\\.\\d{1,2})?");
    private static final String REQUIRED = "required";

    private CompanySettingsGrpcMapper() {}

    public record Update(Long companyId, UpdateCompanySettingsCommand command) {}

    public static Update toUpdate(UpdateCompanySettingsRequest request) {
        var errors = new LinkedHashMap<String, String>();
        if (request.getCompanyId() <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        if (request.getVersion() < 0) {
            errors.put("version", "integerAtLeast(min=0)");
        }
        for (var section : List.of(
                Map.entry("general", request.hasGeneral()), Map.entry("fiscal", request.hasFiscal()),
                Map.entry("finance", request.hasFinance()), Map.entry("inventory", request.hasInventory()),
                Map.entry("documents", request.hasDocuments()))) {
            if (!section.getValue()) errors.put(section.getKey(), REQUIRED);
        }
        if (!errors.isEmpty()) throw invalid(errors);

        var values = new CompanySettingsValues(general(request.getGeneral()), fiscal(request.getFiscal(), errors),
            new CompanySettingsValues.Finance(request.getFinance().getDefaultCreditTermDays()),
            new CompanySettingsValues.Inventory(request.getInventory().getLowStockAlert(),
                request.getInventory().getAllowNegativeStock(), request.getInventory().getExpiryAlertDaysList()),
            documents(request.getDocuments()));
        CompanySettingsValidator.validate(values, errors);
        if (!errors.isEmpty()) throw invalid(errors);
        return new Update(request.getCompanyId(), new UpdateCompanySettingsCommand(request.getVersion(), values));
    }

    public static CompanySettingsResponse toResponse(CompanySettingsView view) {
        var v = view.values();
        var g = v.general();
        var f = v.fiscal();
        var d = v.documents();
        var builder = CompanySettingsResponse.newBuilder()
            .setCompanyId(view.companyId())
            .setVersion(view.version())
            .setGeneral(GeneralSettings.newBuilder().setLanguage(g.language()).setTimezone(g.timezone())
                .setFiscalYearStartMonth(g.fiscalYearStartMonth()).setQuantityDecimals(g.quantityDecimals()))
            .setFiscal(FiscalSettings.newBuilder().setItbisRate(f.itbisRate().toPlainString())
                .setInvoicingMode(f.invoicingMode().name())
                .addAllEnabledReceiptTypes(f.enabledReceiptTypes().stream().map(Enum::name).toList()))
            .setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(v.finance().defaultCreditTermDays()))
            .setInventory(InventorySettings.newBuilder().setLowStockAlert(v.inventory().lowStockAlert())
                .setAllowNegativeStock(v.inventory().allowNegativeStock())
                .addAllExpiryAlertDays(v.inventory().expiryAlertDays()))
            .setDocuments(DocumentSettings.newBuilder().setInvoiceDisplayName(d.invoiceDisplayName())
                .setInvoiceFooter(d.invoiceFooter()).setQuotePrefix(d.quotePrefix()).setReceiptPrefix(d.receiptPrefix())
                .setShowContact(d.showContact()).setEmailInvoiceOnIssue(d.emailInvoiceOnIssue()))
            .setUpdatedBy(view.updatedBy() == null ? "" : view.updatedBy().toString());
        if (view.updatedAt() != null) {
            builder.setUpdatedAt(toTimestamp(view.updatedAt()));
        }
        return builder.build();
    }

    // ---------------------------------------------------------------- sections

    private static CompanySettingsValues.General general(GeneralSettings g) {
        return new CompanySettingsValues.General(g.getLanguage().strip(), g.getTimezone().strip(),
            g.getFiscalYearStartMonth(), g.getQuantityDecimals());
    }

    private static CompanySettingsValues.Fiscal fiscal(FiscalSettings f, Map<String, String> errors) {
        BigDecimal rate = null;
        String rawRate = f.getItbisRate().strip();
        if (RATE.matcher(rawRate).matches()) {
            rate = new BigDecimal(rawRate);
        } else {
            errors.put("fiscal.itbisRate", CompanySettingsValidator.ITBIS_RATE_MESSAGE);
        }
        var mode = parse(InvoicingMode.class, f.getInvoicingMode(), "fiscal.invoicingMode", errors);
        var receipts = new ArrayList<FiscalReceiptType>();
        for (String raw : f.getEnabledReceiptTypesList()) {
            var type = parse(FiscalReceiptType.class, raw, "fiscal.enabledReceiptTypes", errors);
            if (type == null) break;
            if (receipts.contains(type)) {
                errors.putIfAbsent("fiscal.enabledReceiptTypes", "receiptTypesRepeated");
                break;
            }
            receipts.add(type);
        }
        return new CompanySettingsValues.Fiscal(rate, mode, receipts);
    }

    private static CompanySettingsValues.Documents documents(DocumentSettings d) {
        return new CompanySettingsValues.Documents(d.getInvoiceDisplayName().strip(), d.getInvoiceFooter().strip(),
            d.getQuotePrefix().strip(), d.getReceiptPrefix().strip(), d.getShowContact(),
            d.getEmailInvoiceOnIssue());
    }

    // ---------------------------------------------------------------- conversions

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, String field, Map<String, String> errors) {
        String value = raw.strip();
        if (value.isEmpty()) {
            errors.putIfAbsent(field, REQUIRED);
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            errors.putIfAbsent(field, "valueNotAllowedList(values=" + Arrays.stream(type.getEnumConstants())
                .map(Enum::name).collect(Collectors.joining(", ")) + ")");
            return null;
        }
    }

    private static ServiceException invalid(Map<String, String> errors) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
            .map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")));
    }
}
