package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.SupplierAgingRow;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesResponse;
import com.sanigest.contract.purchasing.v1.PayableAging;
import com.sanigest.contract.purchasing.v1.PayableResponse;
import com.sanigest.contract.purchasing.v1.PayableSort;
import com.sanigest.contract.purchasing.v1.PayableStatusFilter;
import com.sanigest.contract.purchasing.v1.PayableSummary;
import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentResponse;
import com.sanigest.contract.purchasing.v1.SupplierPayment;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesResponse;
import com.sanigest.contract.purchasing.v1.Withholdable;
import com.sanigest.contract.purchasing.v1.Withholding;
import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.contract.purchasing.v1.WithholdingInput;
import com.sanigest.gateway.dtos.AgingPageBody;
import com.sanigest.gateway.dtos.AgingTotalsBody;
import com.sanigest.gateway.dtos.SupplierAgingBody;
import com.sanigest.gateway.dtos.PayableBody;
import com.sanigest.gateway.dtos.PayableListItemBody;
import com.sanigest.gateway.dtos.PayablePageBody;
import com.sanigest.gateway.dtos.PayableTotalsBody;
import com.sanigest.gateway.dtos.PaymentBody;
import com.sanigest.gateway.dtos.RegisteredSupplierPaymentBody;
import com.sanigest.gateway.dtos.WithholdableBody;
import com.sanigest.gateway.dtos.WithholdingBody;
import com.sanigest.gateway.dtos.WithholdingRateBody;
import com.sanigest.gateway.utils.RequestShape;

import io.grpc.Status;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Traducción REST ↔ gRPC de cuentas por pagar y pagos a proveedores. En REST los enums van sin prefijo
 * ({@code OVERDUE}); en el contrato, con él. Un valor desconocido en la respuesta indica contratos desalineados
 * (INTERNAL). Los valores REST son los de cuentas por cobrar ({@link ReceivableRestMapper}).
 */
public final class PayableRestMapper {

    public static final String STATUSES = ReceivableRestMapper.STATUSES;
    public static final String AGINGS = ReceivableRestMapper.AGINGS;
    public static final String METHODS = ReceivableRestMapper.METHODS;
    public static final String SORTS = ReceivableRestMapper.SORTS;
    public static final String TYPES = PurchaseRestMapper.TYPES;
    public static final String BOOLEANS = ReceivableRestMapper.BOOLEANS;

    private static final String STATUS_FILTER = "PAYABLE_STATUS_FILTER_";
    private static final String AGING = "PAYABLE_AGING_";
    private static final String METHOD = "SUPPLIER_PAYMENT_METHOD_";
    private static final String PAYMENT_STATUS = "PURCHASE_PAYMENT_STATUS_";
    private static final String TYPE = "PURCHASE_TYPE_";
    private static final String ZERO = "0.00";
    private static final String CONCEPT = "WITHHOLDING_CONCEPT_";
    private static final String ISR = "ISR_";
    private static final String ITBIS = "ITBIS_";
    private static final String ISR_CONCEPTS = "ISR_RENT, ISR_FEES, ISR_OTHER, ISR_TECHNICAL";
    private static final String ITBIS_CONCEPTS = "ITBIS_INDIVIDUAL, ITBIS_PROFESSIONAL, ITBIS_SECURITY";
    private static final Set<String> WITHHOLDING_PROPERTIES = Set.of("isrConcept", "isrBase", "itbisConcept",
        "itbisBase");

    private PayableRestMapper() {}

    public static PayableStatusFilter parseStatus(String value) {
        return parse(value, STATUS_FILTER, PayableStatusFilter.class,
            PayableStatusFilter.PAYABLE_STATUS_FILTER_UNSPECIFIED);
    }

    public static PayableAging parseAging(String value) {
        return parse(value, AGING, PayableAging.class, PayableAging.PAYABLE_AGING_UNSPECIFIED);
    }

    public static SupplierPaymentMethod parseMethod(String value) {
        return parse(value, METHOD, SupplierPaymentMethod.class,
            SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED);
    }

    public static PurchaseType parseType(String value) {
        return PurchaseRestMapper.parseType(value);
    }

    /** {@code dueDate} (por defecto), {@code -dueDate} o {@code -balance}. */
    public static PayableSort parseSort(String value) {
        return switch (value) {
            case "dueDate" -> PayableSort.PAYABLE_SORT_DUE_DATE_ASC;
            case "-dueDate" -> PayableSort.PAYABLE_SORT_DUE_DATE_DESC;
            case "-balance" -> PayableSort.PAYABLE_SORT_BALANCE_DESC;
            default -> null;
        };
    }

    public static Boolean parseBoolean(String value) {
        return ReceivableRestMapper.parseBoolean(value);
    }

    public static PayablePageBody payables(ListPayablesResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new PayablePageBody(r.getPayablesList().stream().map(PayableRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new PayableTotalsBody(s.getOutstanding(), s.getOverdue(), s.getCurrent(), s.getD130(), s.getD3160(),
                s.getD6190(), s.getD90Plus(), s.getPaidInRange()));
    }

    public static AgingPageBody<SupplierAgingBody> bySupplier(ListPayablesBySupplierResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new AgingPageBody<>(r.getSuppliersList().stream().map(PayableRestMapper::supplierAging).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new AgingTotalsBody(s.getOutstanding(), s.getOverdue(), s.getCurrent(), s.getD130(), s.getD3160(),
                s.getD6190(), s.getD90Plus()), r.getAsOf());
    }

    private static SupplierAgingBody supplierAging(SupplierAgingRow row) {
        var a = row.getAmounts();
        return new SupplierAgingBody(row.getSupplierId(), row.getSupplierName(), a.getOutstanding(), a.getOverdue(), a.getCurrent(),
            a.getD130(), a.getD3160(), a.getD6190(), a.getD90Plus());
    }

    public static PayableBody detail(PayableResponse r) {
        var s = r.getPayable();
        return new PayableBody(s.getPurchaseId(), s.getPurchaseNumber(), domainName(s.getType(), TYPE),
            s.getConcept(), s.getLineCount(), s.getSupplierId(), s.getSupplierName(),
            emptyToNull(s.getSupplierInvoiceNumber()), emptyToNull(s.getNcf()), s.getDocumentDate(), s.getDueDate(),
            s.getTotal(), s.getCredited(), s.getDebited(), s.getPaid(), s.getBalance(), paymentStatus(s.getPaymentStatus()), s.getDaysOverdue(),
            r.getPurchaseVersion(), r.getPaymentsList().stream().map(PayableRestMapper::payment).toList(),
            s.getIsrWithheld(), s.getItbisWithheld(), withholdable(r.getWithholdable()), s.getOpeningBalance());
    }

    public static List<WithholdingRateBody> withholdingRates(ListWithholdingRatesResponse r) {
        return r.getRatesList().stream()
            .map(rate -> new WithholdingRateBody(domainName(rate.getConcept(), CONCEPT), rate.getValidFrom(), rate.getRate()))
            .toList();
    }

    /** {@code withholding} de un pago o de una compra de contado; {@code null} si no viene. */
    public static WithholdingInput withholding(RequestShape shape, Map<String, Object> json) {
        var value = shape.optionalObject(json, "withholding");
        if (value == null) {
            return null;
        }
        var nested = shape.nested("withholding");
        nested.onlyAllowed(value, WITHHOLDING_PROPERTIES);
        return WithholdingInput.newBuilder()
            .setIsrConcept(concept(nested, value, "isrConcept", ISR, ISR_CONCEPTS))
            .setIsrBase(nested.optionalText(value, "isrBase"))
            .setItbisConcept(concept(nested, value, "itbisConcept", ITBIS, ITBIS_CONCEPTS))
            .setItbisBase(nested.optionalText(value, "itbisBase"))
            .build();
    }

    private static WithholdingConcept concept(RequestShape shape, Map<String, Object> json, String field, String tax,
            String allowed) {
        return shape.enumParam(field, shape.optionalText(json, field),
            text -> text.startsWith(tax) ? parse(text, CONCEPT, WithholdingConcept.class,
                WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED) : null,
            WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED, allowed);
    }

    public static RegisteredSupplierPaymentBody registered(RegisterSupplierPaymentResponse r) {
        return new RegisteredSupplierPaymentBody(payment(r.getPayment()), r.getBalance(),
            paymentStatus(r.getPaymentStatus()), r.getPurchaseVersion(), r.getIsrWithheld(), r.getItbisWithheld(),
            withholdable(r.getWithholdable()));
    }

    private static PayableListItemBody listItem(PayableSummary s) {
        return new PayableListItemBody(s.getPurchaseId(), s.getPurchaseNumber(), domainName(s.getType(), TYPE),
            s.getConcept(), s.getLineCount(), s.getSupplierId(), s.getSupplierName(),
            emptyToNull(s.getSupplierInvoiceNumber()), emptyToNull(s.getNcf()), s.getDocumentDate(), s.getDueDate(),
            s.getTotal(), s.getCredited(), s.getDebited(), s.getPaid(), s.getBalance(), paymentStatus(s.getPaymentStatus()), s.getDaysOverdue(),
            s.getOpeningBalance());
    }

    private static PaymentBody payment(SupplierPayment p) {
        return new PaymentBody(p.getId(), p.getNumber(), p.getAmount(), p.getPaymentDate(),
            domainName(p.getMethod(), METHOD), emptyToNull(p.getReference()), emptyToNull(p.getNotes()),
            p.getCreatedBy(), p.hasCreatedAt() ? instant(p.getCreatedAt()) : null,
            p.hasWithholding() ? orZero(p.getWithholding().getIsrAmount()) : ZERO,
            p.hasWithholding() ? orZero(p.getWithholding().getItbisAmount()) : ZERO,
            p.getPaidOut(), p.hasWithholding() ? withholding(p.getWithholding()) : null);
    }

    private static WithholdingBody withholding(Withholding w) {
        return new WithholdingBody(tax(w.getIsrConcept(), w.getIsrRate(), w.getIsrBase(), w.getIsrAmount()),
            tax(w.getItbisConcept(), w.getItbisRate(), w.getItbisBase(), w.getItbisAmount()));
    }

    private static WithholdingBody.Tax tax(WithholdingConcept concept, String rate, String base, String amount) {
        return concept == WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED ? null
            : new WithholdingBody.Tax(domainName(concept, CONCEPT), rate, base, amount);
    }

    private static WithholdableBody withholdable(Withholdable w) {
        return new WithholdableBody(w.getIsrBase(), w.getItbisBase(),
            w.getIsrConcept() == WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED ? null
                : domainName(w.getIsrConcept(), CONCEPT), emptyToNull(w.getSupplierTaxId()));
    }

    private static String orZero(String value) {
        return value.isEmpty() ? ZERO : value;
    }

    /** Una cuenta por pagar siempre está registrada: tiene estado de pago. */
    private static String paymentStatus(PurchasePaymentStatus value) {
        return domainName(value, PAYMENT_STATUS);
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Purchasing Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }
}
