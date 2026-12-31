package com.sanigest.gateway.mappers;

import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleSort;
import com.sanigest.contract.billing.v1.SaleSummary;
import com.sanigest.gateway.dtos.SaleBody;
import com.sanigest.gateway.dtos.SalePageBody;
import com.sanigest.gateway.dtos.SaleTotalsBody;

import io.grpc.Status;

import java.util.Locale;

/**
 * REST ↔ gRPC translation of sales. In REST enums have no prefix ({@code CREDIT}); in the contract, they do. An unknown
 * value in the response means misaligned contracts (INTERNAL).
 */
public final class SaleRestMapper {

    public static final String CONDITIONS = "CASH, CREDIT";
    public static final String PAYMENT_STATUSES = "PAID, PENDING, PARTIAL";
    public static final String SORTS = "-issueDate, issueDate, -total";

    private static final String CONDITION = "INVOICE_PAYMENT_CONDITION_";
    private static final String PAYMENT_STATUS = "INVOICE_PAYMENT_STATUS_";
    private static final String RECEIPT_TYPE = "INVOICE_RECEIPT_TYPE_";

    private SaleRestMapper() {}

    public static InvoicePaymentCondition parseCondition(String value) {
        return parse(value, CONDITION, InvoicePaymentCondition.class,
            InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED);
    }

    public static InvoicePaymentStatus parsePaymentStatus(String value) {
        return parse(value, PAYMENT_STATUS, InvoicePaymentStatus.class,
            InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED);
    }

    /** {@code -issueDate} (default), {@code issueDate} or {@code -total}. */
    public static SaleSort parseSort(String value) {
        return switch (value) {
            case "-issueDate" -> SaleSort.SALE_SORT_ISSUE_DATE_DESC;
            case "issueDate" -> SaleSort.SALE_SORT_ISSUE_DATE_ASC;
            case "-total" -> SaleSort.SALE_SORT_TOTAL_DESC;
            default -> null;
        };
    }

    public static SalePageBody sales(ListSalesResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new SalePageBody(r.getSalesList().stream().map(SaleRestMapper::sale).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new SaleTotalsBody(s.getTotal(), s.getCash(), s.getCredit(), s.getCount(), s.getAverageTicket(),
                s.getOutstanding()));
    }

    public static SaleBody detail(SaleResponse r) {
        return sale(r.getSale());
    }

    private static SaleBody sale(SaleSummary s) {
        return new SaleBody(s.getInvoiceId(), s.getNumber(), s.getNcf(), domainName(s.getReceiptType(), RECEIPT_TYPE),
            s.getCustomerId(), s.getCustomerName(), s.getIssueDate(), domainName(s.getPaymentCondition(), CONDITION),
            s.getTotal(), s.getCollected(), s.getBalance(), domainName(s.getPaymentStatus(), PAYMENT_STATUS),
            s.getCredited());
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
            throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }
}
