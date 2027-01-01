package com.sanigest.company.mappers;

import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toTimestamp;

import com.sanigest.company.dtos.command.UpdateCompanySettingsCommand;
import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.company.dtos.view.CompanySettingsView;
import com.sanigest.company.enums.type.FiscalReceiptType;
import com.sanigest.company.enums.type.InvoicingMode;
import com.sanigest.company.utils.validator.CompanySettingsValidator;
import com.sanigest.contract.company.v1.CompanySettingsResponse;
import com.sanigest.contract.company.v1.DocumentSettings;
import com.sanigest.contract.company.v1.FinanceSettings;
import com.sanigest.contract.company.v1.FiscalSettings;
import com.sanigest.contract.company.v1.GeneralSettings;
import com.sanigest.contract.company.v1.InventorySettings;
import com.sanigest.contract.company.v1.UpdateCompanySettingsRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;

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
        if (!errors.isEmpty()) throw invalidSettings(errors);

        var values = new CompanySettingsValues(toGeneral(request.getGeneral()), toFiscal(request.getFiscal(), errors),
            new CompanySettingsValues.Finance(request.getFinance().getDefaultCreditTermDays()),
            new CompanySettingsValues.Inventory(request.getInventory().getLowStockAlert(),
                request.getInventory().getAllowNegativeStock(), request.getInventory().getExpiryAlertDaysList()),
            toDocuments(request.getDocuments()));
        CompanySettingsValidator.validate(values, errors);
        if (!errors.isEmpty()) throw invalidSettings(errors);
        return new Update(request.getCompanyId(), new UpdateCompanySettingsCommand(request.getVersion(), values));
    }

    public static CompanySettingsResponse toResponse(CompanySettingsView view) {
        var companySettingsValues = view.values();
        var general = companySettingsValues.general();
        var fiscal = companySettingsValues.fiscal();
        var documents = companySettingsValues.documents();
        var builder = CompanySettingsResponse.newBuilder()
            .setCompanyId(view.companyId())
            .setVersion(view.version())
            .setGeneral(GeneralSettings.newBuilder().setLanguage(general.language()).setTimezone(general.timezone())
                .setFiscalYearStartMonth(general.fiscalYearStartMonth())
                .setQuantityDecimals(general.quantityDecimals()))
            .setFiscal(FiscalSettings.newBuilder().setItbisRate(fiscal.itbisRate().toPlainString())
                .setInvoicingMode(fiscal.invoicingMode().name())
                .addAllEnabledReceiptTypes(fiscal.enabledReceiptTypes().stream().map(Enum::name).toList()))
            .setFinance(FinanceSettings.newBuilder()
                .setDefaultCreditTermDays(companySettingsValues.finance().defaultCreditTermDays()))
            .setInventory(InventorySettings.newBuilder()
                .setLowStockAlert(companySettingsValues.inventory().lowStockAlert())
                .setAllowNegativeStock(companySettingsValues.inventory().allowNegativeStock())
                .addAllExpiryAlertDays(companySettingsValues.inventory().expiryAlertDays()))
            .setDocuments(DocumentSettings.newBuilder().setInvoiceDisplayName(documents.invoiceDisplayName())
                .setInvoiceFooter(documents.invoiceFooter()).setQuotePrefix(documents.quotePrefix())
                .setReceiptPrefix(documents.receiptPrefix())
                .setShowContact(documents.showContact()).setEmailInvoiceOnIssue(documents.emailInvoiceOnIssue()))
            .setUpdatedBy(view.updatedBy() == null ? "" : view.updatedBy().toString());
        if (view.updatedAt() != null) {
            builder.setUpdatedAt(toTimestamp(view.updatedAt()));
        }
        return builder.build();
    }

    // ---------------------------------------------------------------- sections

    private static CompanySettingsValues.General toGeneral(GeneralSettings generalSettings) {
        return new CompanySettingsValues.General(generalSettings.getLanguage().strip(),
            generalSettings.getTimezone().strip(),
            generalSettings.getFiscalYearStartMonth(), generalSettings.getQuantityDecimals());
    }

    private static CompanySettingsValues.Fiscal toFiscal(FiscalSettings fiscalSettings, Map<String, String> errors) {
        BigDecimal rate = null;
        String rawRate = fiscalSettings.getItbisRate().strip();
        if (RATE.matcher(rawRate).matches()) {
            rate = new BigDecimal(rawRate);
        } else {
            errors.put("fiscal.itbisRate", CompanySettingsValidator.ITBIS_RATE_MESSAGE);
        }
        var mode = parse(InvoicingMode.class, fiscalSettings.getInvoicingMode(), "fiscal.invoicingMode", errors);
        var receipts = new ArrayList<FiscalReceiptType>();
        for (String raw : fiscalSettings.getEnabledReceiptTypesList()) {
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

    private static CompanySettingsValues.Documents toDocuments(DocumentSettings documentSettings) {
        return new CompanySettingsValues.Documents(documentSettings.getInvoiceDisplayName().strip(),
            documentSettings.getInvoiceFooter().strip(),
            documentSettings.getQuotePrefix().strip(), documentSettings.getReceiptPrefix().strip(),
            documentSettings.getShowContact(),
            documentSettings.getEmailInvoiceOnIssue());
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
        } catch (IllegalArgumentException exception) {
            errors.putIfAbsent(field, "valueNotAllowedList(values=" + Arrays.stream(type.getEnumConstants())
                .map(Enum::name).collect(Collectors.joining(", ")) + ")");
            return null;
        }
    }

    private static ServiceException invalidSettings(Map<String, String> errors) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
            .map(entry -> entry.getKey() + ": " + entry.getValue()).collect(Collectors.joining("; ")));
    }
}
