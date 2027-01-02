package com.sanigest.gateway.mappers.invoice;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.gateway.utils.validator.RequestValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parts of the JSON body that invoices, quotes and recurring invoices share. */
public final class InvoiceRequestMapper {

    /** One more than the service's maximum (200): the service reports the limit with its business message. */
    public static final int MAX_LINES = 201;

    private static final Set<String> LINE_PROPERTIES = Set.of("productId", "quantity", "unitPrice", "discountPercent",
        "itbisRate", "itbisExempt", "manualPrice", "unit");

    private static final Set<String> INVOICE_LINE_PROPERTIES = Set.of("productId", "quantity", "unitPrice", "discountPercent",
        "itbisRate", "itbisExempt", "manualPrice", "unit", "lot", "serials");

    private InvoiceRequestMapper() {}

    /** Absent, from operations. */
    public static IncomeType incomeType(RequestValidator validator, Map<String, Object> json) {
        return validator.enumParam("incomeType", validator.optionalText(json, "incomeType"),
            InvoiceRestMapper::parseIncomeType,
            IncomeType.INCOME_TYPE_UNSPECIFIED, InvoiceRestMapper.INCOME_TYPES);
    }

    /** Those of a quote or a recurring invoice: they do not say the lot or the serial numbers. */
    public static List<InvoiceLineInput> lineInputs(Map<String, Object> json, RequestValidator validator) {
        return lineInputs(json, validator, LINE_PROPERTIES);
    }

    public static List<InvoiceLineInput> invoiceLineInputs(Map<String, Object> json, RequestValidator validator) {
        return lineInputs(json, validator, INVOICE_LINE_PROPERTIES);
    }

    private static List<InvoiceLineInput> lineInputs(Map<String, Object> json, RequestValidator validator,
        Set<String> properties) {
        var inputs = new ArrayList<InvoiceLineInput>();
        var lines = validator.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineValidator = validator.atPath("lines[" + i + "]");
            lineValidator.onlyAllowed(line, properties);
            inputs.add(InvoiceLineInput.newBuilder()
                .setProductId(lineValidator.optionalText(line, "productId"))
                .setQuantity(lineValidator.optionalText(line, "quantity"))
                .setUnitPrice(lineValidator.optionalText(line, "unitPrice"))
                .setDiscountPercent(lineValidator.optionalText(line, "discountPercent"))
                .setItbisRate(lineValidator.optionalText(line, "itbisRate"))
                .setItbisExempt(lineValidator.optionalBoolean(line, "itbisExempt"))
                .setManualPrice(lineValidator.optionalBoolean(line, "manualPrice"))
                .setUnit(lineValidator.optionalText(line, "unit"))
                .setLot(lineValidator.optionalText(line, "lot")).addAllSerials(lineValidator.parseSerials(line))
                .build());
        }
        return inputs;
    }
}
