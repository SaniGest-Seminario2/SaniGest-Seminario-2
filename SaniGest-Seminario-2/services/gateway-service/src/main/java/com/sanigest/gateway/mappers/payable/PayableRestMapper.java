package com.sanigest.gateway.mappers.payable;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesResponse;
import com.sanigest.contract.purchasing.v1.PayableAging;
import com.sanigest.contract.purchasing.v1.PayableResponse;
import com.sanigest.contract.purchasing.v1.PayableSort;
import com.sanigest.contract.purchasing.v1.PayableStatusFilter;
import com.sanigest.contract.purchasing.v1.PayableSummary;
import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentResponse;
import com.sanigest.contract.purchasing.v1.SupplierAgingRow;
import com.sanigest.contract.purchasing.v1.SupplierPayment;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.contract.purchasing.v1.Withholdable;
import com.sanigest.contract.purchasing.v1.Withholding;
import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.contract.purchasing.v1.WithholdingInput;
import com.sanigest.gateway.dtos.common.AgingPageBody;
import com.sanigest.gateway.dtos.common.AgingTotalsBody;
import com.sanigest.gateway.dtos.payable.PayableBody;
import com.sanigest.gateway.dtos.payable.PayableListItemBody;
import com.sanigest.gateway.dtos.payable.PayablePageBody;
import com.sanigest.gateway.dtos.payable.PayableTotalsBody;
import com.sanigest.gateway.dtos.payable.RegisteredSupplierPaymentBody;
import com.sanigest.gateway.dtos.payable.SupplierAgingBody;
import com.sanigest.gateway.dtos.purchase.WithholdingBody;
import com.sanigest.gateway.dtos.purchase.WithholdingRateBody;
import com.sanigest.gateway.dtos.receivable.PaymentBody;
import com.sanigest.gateway.dtos.receivable.WithholdableBody;
import com.sanigest.gateway.mappers.purchase.PurchaseRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.utils.validator.RequestValidator;

import io.grpc.Status;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * REST ↔ gRPC translation of accounts payable and supplier payments. In REST enums have no prefix
 * ({@code OVERDUE}); in the contract, they do. An unknown value in the response means misaligned contracts
 * (INTERNAL). The REST values are those of accounts receivable ({@link ReceivableRestMapper}).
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

    /** {@code dueDate} (default), {@code -dueDate} or {@code -balance}. */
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

    public static PayablePageBody toPayables(ListPayablesResponse response) {
        var page = response.getPage();
        var payableTotals = response.getSummary();
        return new PayablePageBody(response.getPayablesList().stream().map(PayableRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new PayableTotalsBody(payableTotals.getOutstanding(), payableTotals.getOverdue(),
                payableTotals.getCurrent(), payableTotals.getD130(), payableTotals.getD3160(),
                payableTotals.getD6190(), payableTotals.getD90Plus(), payableTotals.getPaidInRange()));
    }

    public static AgingPageBody<SupplierAgingBody> bySupplier(ListPayablesBySupplierResponse response) {
        var page = response.getPage();
        var agingAmounts = response.getSummary();
        return new AgingPageBody<>(response.getSuppliersList().stream().map(PayableRestMapper::supplierAging).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new AgingTotalsBody(agingAmounts.getOutstanding(), agingAmounts.getOverdue(), agingAmounts.getCurrent(),
                agingAmounts.getD130(), agingAmounts.getD3160(),
                agingAmounts.getD6190(), agingAmounts.getD90Plus()), response.getAsOf());
    }

    private static SupplierAgingBody supplierAging(SupplierAgingRow row) {
        var agingAmounts = row.getAmounts();
        return new SupplierAgingBody(row.getSupplierId(), row.getSupplierName(), agingAmounts.getOutstanding(),
            agingAmounts.getOverdue(), agingAmounts.getCurrent(),
            agingAmounts.getD130(), agingAmounts.getD3160(), agingAmounts.getD6190(), agingAmounts.getD90Plus());
    }

    public static PayableBody toDetail(PayableResponse response) {
        var payableSummary = response.getPayable();
        return new PayableBody(payableSummary.getPurchaseId(), payableSummary.getPurchaseNumber(),
            domainName(payableSummary.getType(), TYPE),
            payableSummary.getConcept(), payableSummary.getLineCount(), payableSummary.getSupplierId(),
            payableSummary.getSupplierName(),
            emptyToNull(payableSummary.getSupplierInvoiceNumber()), emptyToNull(payableSummary.getNcf()),
            payableSummary.getDocumentDate(), payableSummary.getDueDate(),
            payableSummary.getTotal(), payableSummary.getCredited(), payableSummary.getDebited(),
            payableSummary.getPaid(), payableSummary.getBalance(), paymentStatus(payableSummary.getPaymentStatus()),
            payableSummary.getDaysOverdue(),
            response.getPurchaseVersion(),
            response.getPaymentsList().stream().map(PayableRestMapper::toPayment).toList(),
            payableSummary.getIsrWithheld(), payableSummary.getItbisWithheld(),
            toWithholdable(response.getWithholdable()), payableSummary.getOpeningBalance());
    }

    public static List<WithholdingRateBody> withholdingRates(ListWithholdingRatesResponse response) {
        return response.getRatesList().stream()
            .map(rate -> new WithholdingRateBody(domainName(rate.getConcept(), CONCEPT), rate.getValidFrom(), rate.getRate()))
            .toList();
    }

    /** {@code withholding} of a payment or of a cash purchase; {@code null} if it does not come. */
    public static WithholdingInput parseWithholding(RequestValidator validator, Map<String, Object> json) {
        var value = validator.optionalObject(json, "withholding");
        if (value == null) {
            return null;
        }
        var nested = validator.atPath("withholding");
        nested.onlyAllowed(value, WITHHOLDING_PROPERTIES);
        return WithholdingInput.newBuilder()
            .setIsrConcept(parseConcept(nested, value, "isrConcept", ISR, ISR_CONCEPTS))
            .setIsrBase(nested.optionalText(value, "isrBase"))
            .setItbisConcept(parseConcept(nested, value, "itbisConcept", ITBIS, ITBIS_CONCEPTS))
            .setItbisBase(nested.optionalText(value, "itbisBase"))
            .build();
    }

    private static WithholdingConcept parseConcept(RequestValidator validator, Map<String, Object> json, String field,
        String tax,
            String allowed) {
        return validator.enumParam(field, validator.optionalText(json, field),
            text -> text.startsWith(tax) ? parse(text, CONCEPT, WithholdingConcept.class,
                WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED) : null,
            WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED, allowed);
    }

    public static RegisteredSupplierPaymentBody toRegistered(RegisterSupplierPaymentResponse response) {
        return new RegisteredSupplierPaymentBody(toPayment(response.getPayment()), response.getBalance(),
            paymentStatus(response.getPaymentStatus()), response.getPurchaseVersion(), response.getIsrWithheld(),
            response.getItbisWithheld(),
            toWithholdable(response.getWithholdable()));
    }

    private static PayableListItemBody listItem(PayableSummary payableSummary) {
        return new PayableListItemBody(payableSummary.getPurchaseId(), payableSummary.getPurchaseNumber(),
            domainName(payableSummary.getType(), TYPE),
            payableSummary.getConcept(), payableSummary.getLineCount(), payableSummary.getSupplierId(),
            payableSummary.getSupplierName(),
            emptyToNull(payableSummary.getSupplierInvoiceNumber()), emptyToNull(payableSummary.getNcf()),
            payableSummary.getDocumentDate(), payableSummary.getDueDate(),
            payableSummary.getTotal(), payableSummary.getCredited(), payableSummary.getDebited(),
            payableSummary.getPaid(), payableSummary.getBalance(), paymentStatus(payableSummary.getPaymentStatus()),
            payableSummary.getDaysOverdue(),
            payableSummary.getOpeningBalance());
    }

    private static PaymentBody toPayment(SupplierPayment supplierPayment) {
        return new PaymentBody(supplierPayment.getId(), supplierPayment.getNumber(), supplierPayment.getAmount(),
            supplierPayment.getPaymentDate(),
            domainName(supplierPayment.getMethod(), METHOD), emptyToNull(supplierPayment.getReference()),
            emptyToNull(supplierPayment.getNotes()),
            supplierPayment.getCreatedBy(),
            supplierPayment.hasCreatedAt() ? toInstant(supplierPayment.getCreatedAt()) : null,
            supplierPayment.hasWithholding() ? orZero(supplierPayment.getWithholding().getIsrAmount()) : ZERO,
            supplierPayment.hasWithholding() ? orZero(supplierPayment.getWithholding().getItbisAmount()) : ZERO,
            supplierPayment.getPaidOut(), supplierPayment.hasWithholding()
            ? toWithholding(supplierPayment.getWithholding()) : null);
    }

    private static WithholdingBody toWithholding(Withholding withholding) {
        return new WithholdingBody(toTax(withholding.getIsrConcept(), withholding.getIsrRate(),
            withholding.getIsrBase(), withholding.getIsrAmount()),
            toTax(withholding.getItbisConcept(), withholding.getItbisRate(), withholding.getItbisBase(),
                withholding.getItbisAmount()));
    }

    private static WithholdingBody.Tax toTax(WithholdingConcept concept, String rate, String base, String amount) {
        return concept == WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED ? null
            : new WithholdingBody.Tax(domainName(concept, CONCEPT), rate, base, amount);
    }

    private static WithholdableBody toWithholdable(Withholdable withholdable) {
        return new WithholdableBody(withholdable.getIsrBase(), withholdable.getItbisBase(),
            withholdable.getIsrConcept() == WithholdingConcept.WITHHOLDING_CONCEPT_UNSPECIFIED ? null
                : domainName(withholdable.getIsrConcept(), CONCEPT), emptyToNull(withholdable.getSupplierTaxId()));
    }

    private static String orZero(String value) {
        return value.isEmpty() ? ZERO : value;
    }

    /** A payable is always registered: it has a payment status. */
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
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }
}
