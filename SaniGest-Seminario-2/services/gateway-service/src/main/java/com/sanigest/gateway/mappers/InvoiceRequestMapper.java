package com.sanigest.gateway.mappers;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.gateway.utils.RequestShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parts of the JSON body that invoices, quotes and recurring invoices share. */
public final class InvoiceRequestMapper {

    /** One more than the service's maximum (200): the service reports the limit with its business message. */
    public static final int MAX_LINES = 201;

    private static final Set<String> LINE_PROPERTIES = Set.of("productId", "quantity", "unitPrice", "discountPercent",
        "itbisRate", "itbisExempt");

    private static final Set<String> INVOICE_LINE_PROPERTIES = Set.of("productId", "quantity", "unitPrice", "discountPercent",
        "itbisRate", "itbisExempt", "lot", "serials");

    private InvoiceRequestMapper() {}

    /** Absent, from operations. */
    public static IncomeType incomeType(RequestShape shape, Map<String, Object> json) {
        return shape.enumParam("incomeType", shape.optionalText(json, "incomeType"), InvoiceRestMapper::parseIncomeType,
            IncomeType.INCOME_TYPE_UNSPECIFIED, InvoiceRestMapper.INCOME_TYPES);
    }

    /** Those of a quote or a recurring invoice: they do not say the lot or the serial numbers. */
    public static List<InvoiceLineInput> lineInputs(Map<String, Object> json, RequestShape shape) {
        return lineInputs(json, shape, LINE_PROPERTIES);
    }

    public static List<InvoiceLineInput> invoiceLineInputs(Map<String, Object> json, RequestShape shape) {
        return lineInputs(json, shape, INVOICE_LINE_PROPERTIES);
    }

    private static List<InvoiceLineInput> lineInputs(Map<String, Object> json, RequestShape shape, Set<String> properties) {
        var inputs = new ArrayList<InvoiceLineInput>();
        var lines = shape.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested("lines[" + i + "]");
            lineShape.onlyAllowed(line, properties);
            inputs.add(InvoiceLineInput.newBuilder()
                .setProductId(lineShape.optionalText(line, "productId"))
                .setQuantity(lineShape.optionalText(line, "quantity"))
                .setUnitPrice(lineShape.optionalText(line, "unitPrice"))
                .setDiscountPercent(lineShape.optionalText(line, "discountPercent"))
                .setItbisRate(lineShape.optionalText(line, "itbisRate"))
                .setItbisExempt(lineShape.optionalBoolean(line, "itbisExempt"))
                .setLot(lineShape.optionalText(line, "lot")).addAllSerials(lineShape.serials(line)).build());
        }
        return inputs;
    }
}
