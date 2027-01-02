package com.sanigest.gateway.mappers.receivable;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CustomerAgingRow;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.Payment;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ReceivableAging;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableSort;
import com.sanigest.contract.billing.v1.ReceivableStatusFilter;
import com.sanigest.contract.billing.v1.ReceivableSummary;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.contract.billing.v1.ReminderScheduleResponse;
import com.sanigest.contract.billing.v1.SendCollectionReminderResponse;
import com.sanigest.gateway.dtos.common.AgingPageBody;
import com.sanigest.gateway.dtos.common.AgingTotalsBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.receivable.CustomerAgingBody;
import com.sanigest.gateway.dtos.receivable.CustomerBalanceBody;
import com.sanigest.gateway.dtos.receivable.CustomerPaymentBody;
import com.sanigest.gateway.dtos.receivable.PaymentBody;
import com.sanigest.gateway.dtos.receivable.ReceivableBody;
import com.sanigest.gateway.dtos.receivable.ReceivableListItemBody;
import com.sanigest.gateway.dtos.receivable.ReceivablePageBody;
import com.sanigest.gateway.dtos.receivable.ReceivableTotalsBody;
import com.sanigest.gateway.dtos.receivable.RegisteredPaymentBody;
import com.sanigest.gateway.dtos.receivable.ReminderScheduleBody;
import com.sanigest.gateway.dtos.receivable.SentReminderBody;

import io.grpc.Status;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of accounts receivable and collections. In REST enums have no prefix ({@code OVERDUE});
 * in the contract, they do. An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class ReceivableRestMapper {

    public static final String STATUSES = "PENDING, PARTIAL, PAID, OVERDUE";
    public static final String AGINGS = "CURRENT, D1_30, D31_60, D61_90, D90_PLUS";
    public static final String METHODS = "CASH, TRANSFER, CARD, CHECK";
    public static final String SORTS = "dueDate, -dueDate, -balance";
    public static final String BOOLEANS = "true, false";

    private static final String STATUS_FILTER = "RECEIVABLE_STATUS_FILTER_";
    private static final String AGING = "RECEIVABLE_AGING_";
    private static final String METHOD = "PAYMENT_METHOD_";
    private static final String PAYMENT_STATUS = "INVOICE_PAYMENT_STATUS_";

    private ReceivableRestMapper() {}

    public static List<CustomerBalanceBody> toBalances(CustomerBalancesResponse response) {
        return response.getBalancesList().stream()
            .map(customerBalance -> new CustomerBalanceBody(customerBalance.getCustomerId(),
                customerBalance.getOutstanding())).toList();
    }

    public static ReceivableStatusFilter parseStatus(String value) {
        return parse(value, STATUS_FILTER, ReceivableStatusFilter.class,
            ReceivableStatusFilter.RECEIVABLE_STATUS_FILTER_UNSPECIFIED);
    }

    public static ReceivableAging parseAging(String value) {
        return parse(value, AGING, ReceivableAging.class, ReceivableAging.RECEIVABLE_AGING_UNSPECIFIED);
    }

    public static PaymentMethod parseMethod(String value) {
        return parse(value, METHOD, PaymentMethod.class, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED);
    }

    /** {@code dueDate} (default), {@code -dueDate} or {@code -balance}. */
    public static ReceivableSort parseSort(String value) {
        return switch (value) {
            case "dueDate" -> ReceivableSort.RECEIVABLE_SORT_DUE_DATE_ASC;
            case "-dueDate" -> ReceivableSort.RECEIVABLE_SORT_DUE_DATE_DESC;
            case "-balance" -> ReceivableSort.RECEIVABLE_SORT_BALANCE_DESC;
            default -> null;
        };
    }

    public static Boolean parseBoolean(String value) {
        return switch (value) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> null;
        };
    }

    public static ReceivablePageBody toReceivables(ListReceivablesResponse response) {
        var page = response.getPage();
        var receivableTotals = response.getSummary();
        return new ReceivablePageBody(response.getReceivablesList().stream().map(ReceivableRestMapper::listItem)
            .toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new ReceivableTotalsBody(receivableTotals.getOutstanding(), receivableTotals.getOverdue(),
                receivableTotals.getCurrent(), receivableTotals.getD130(), receivableTotals.getD3160(),
                receivableTotals.getD6190(), receivableTotals.getD90Plus(), receivableTotals.getCollectedInRange()));
    }

    public static AgingPageBody<CustomerAgingBody> byCustomer(ListReceivablesByCustomerResponse response) {
        var page = response.getPage();
        var agingAmounts = response.getSummary();
        return new AgingPageBody<>(response.getCustomersList().stream().map(ReceivableRestMapper::customerAging)
            .toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new AgingTotalsBody(agingAmounts.getOutstanding(), agingAmounts.getOverdue(), agingAmounts.getCurrent(),
                agingAmounts.getD130(), agingAmounts.getD3160(),
                agingAmounts.getD6190(), agingAmounts.getD90Plus()), response.getAsOf());
    }

    private static CustomerAgingBody customerAging(CustomerAgingRow row) {
        var agingAmounts = row.getAmounts();
        return new CustomerAgingBody(row.getCustomerId(), row.getCustomerName(), agingAmounts.getOutstanding(),
            agingAmounts.getOverdue(), agingAmounts.getCurrent(),
            agingAmounts.getD130(), agingAmounts.getD3160(), agingAmounts.getD6190(), agingAmounts.getD90Plus());
    }

    public static PageBody<CustomerPaymentBody> toCustomerPayments(ListCustomerPaymentsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getPaymentsList().stream().map(item -> new CustomerPaymentBody(item.getInvoiceId(),
            item.getInvoiceNumber(), toPayment(item.getPayment()))).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static ReceivableBody toDetail(ReceivableResponse response) {
        var receivableSummary = response.getReceivable();
        return new ReceivableBody(receivableSummary.getInvoiceId(), receivableSummary.getInvoiceNumber(),
            receivableSummary.getNcf(), receivableSummary.getCustomerId(),
            receivableSummary.getCustomerName(), receivableSummary.getIssueDate(), receivableSummary.getDueDate(),
            receivableSummary.getTotal(), receivableSummary.getCollected(), receivableSummary.getBalance(),
            paymentStatus(receivableSummary.getPaymentStatus()), receivableSummary.getDaysOverdue(),
            response.getInvoiceVersion(),
            response.getPaymentsList().stream().map(ReceivableRestMapper::toPayment).toList(),
            receivableSummary.getCredited(),
            receivableSummary.getIsrWithheld(), receivableSummary.getItbisWithheld(), response.getIsrWithholdable(),
            response.getItbisWithholdable(),
            receivableSummary.getOpeningBalance(),
            response.getLastReminderOn().isEmpty() ? null : response.getLastReminderOn());
    }

    public static ReminderScheduleBody schedule(ReminderScheduleResponse response) {
        return new ReminderScheduleBody(response.getDaysList(), response.getIncluded());
    }

    public static SentReminderBody toReminded(SendCollectionReminderResponse response) {
        return new SentReminderBody(response.getRecipientEmail(), response.getDocuments(), response.getTotal(),
            response.getSentOn());
    }

    public static RegisteredPaymentBody toRegistered(RegisterPaymentResponse response) {
        return new RegisteredPaymentBody(toPayment(response.getPayment()), response.getBalance(),
            paymentStatus(response.getPaymentStatus()),
            response.getInvoiceVersion(), response.getIsrWithheld(), response.getItbisWithheld());
    }

    private static ReceivableListItemBody listItem(ReceivableSummary receivableSummary) {
        return new ReceivableListItemBody(receivableSummary.getInvoiceId(), receivableSummary.getInvoiceNumber(),
            receivableSummary.getNcf(), receivableSummary.getCustomerId(),
            receivableSummary.getCustomerName(), receivableSummary.getIssueDate(), receivableSummary.getDueDate(),
            receivableSummary.getTotal(), receivableSummary.getCollected(), receivableSummary.getBalance(),
            paymentStatus(receivableSummary.getPaymentStatus()), receivableSummary.getDaysOverdue(),
            receivableSummary.getCredited(), receivableSummary.getOpeningBalance());
    }

    /** Without a method, the customer only handed over the withholding certificate: no money came in. */
    private static PaymentBody toPayment(Payment payment) {
        return new PaymentBody(payment.getId(), payment.getNumber(), payment.getAmount(), payment.getPaymentDate(),
            payment.getMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null
            : domainName(payment.getMethod(), METHOD),
            emptyToNull(payment.getReference()), emptyToNull(payment.getNotes()), payment.getCreatedBy(),
            payment.hasCreatedAt() ? toInstant(payment.getCreatedAt()) : null, payment.getIsrWithheld(),
            payment.getItbisWithheld(),
            payment.getReceived(), null);
    }

    /** A receivable is always issued: it has a payment status. */
    private static String paymentStatus(InvoicePaymentStatus value) {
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
            throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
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
