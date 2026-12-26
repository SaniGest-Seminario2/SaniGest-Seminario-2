package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CustomerAgingRow;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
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
import com.sanigest.gateway.dtos.AgingPageBody;
import com.sanigest.gateway.dtos.AgingTotalsBody;
import com.sanigest.gateway.dtos.CustomerAgingBody;
import com.sanigest.gateway.dtos.CustomerBalanceBody;
import com.sanigest.gateway.dtos.PaymentBody;
import com.sanigest.gateway.dtos.ReceivableBody;
import com.sanigest.gateway.dtos.ReceivableListItemBody;
import com.sanigest.gateway.dtos.ReceivablePageBody;
import com.sanigest.gateway.dtos.ReceivableTotalsBody;
import com.sanigest.gateway.dtos.RegisteredPaymentBody;
import com.sanigest.gateway.dtos.ReminderScheduleBody;
import com.sanigest.gateway.dtos.SentReminderBody;

import io.grpc.Status;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de cuentas por cobrar y cobros. En REST los enums van sin prefijo ({@code OVERDUE}); en el
 * contrato, con él. Un valor desconocido en la respuesta indica contratos desalineados (INTERNAL).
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

    public static List<CustomerBalanceBody> balances(CustomerBalancesResponse r) {
        return r.getBalancesList().stream().map(b -> new CustomerBalanceBody(b.getCustomerId(), b.getOutstanding())).toList();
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

    /** {@code dueDate} (por defecto), {@code -dueDate} o {@code -balance}. */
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

    public static ReceivablePageBody receivables(ListReceivablesResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new ReceivablePageBody(r.getReceivablesList().stream().map(ReceivableRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new ReceivableTotalsBody(s.getOutstanding(), s.getOverdue(), s.getCurrent(), s.getD130(), s.getD3160(),
                s.getD6190(), s.getD90Plus(), s.getCollectedInRange()));
    }

    public static AgingPageBody<CustomerAgingBody> byCustomer(ListReceivablesByCustomerResponse r) {
        var page = r.getPage();
        var s = r.getSummary();
        return new AgingPageBody<>(r.getCustomersList().stream().map(ReceivableRestMapper::customerAging).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
            new AgingTotalsBody(s.getOutstanding(), s.getOverdue(), s.getCurrent(), s.getD130(), s.getD3160(),
                s.getD6190(), s.getD90Plus()), r.getAsOf());
    }

    private static CustomerAgingBody customerAging(CustomerAgingRow row) {
        var a = row.getAmounts();
        return new CustomerAgingBody(row.getCustomerId(), row.getCustomerName(), a.getOutstanding(), a.getOverdue(), a.getCurrent(),
            a.getD130(), a.getD3160(), a.getD6190(), a.getD90Plus());
    }

    public static ReceivableBody detail(ReceivableResponse r) {
        var s = r.getReceivable();
        return new ReceivableBody(s.getInvoiceId(), s.getInvoiceNumber(), s.getNcf(), s.getCustomerId(),
            s.getCustomerName(), s.getIssueDate(), s.getDueDate(), s.getTotal(), s.getCollected(), s.getBalance(),
            paymentStatus(s.getPaymentStatus()), s.getDaysOverdue(), r.getInvoiceVersion(),
            r.getPaymentsList().stream().map(ReceivableRestMapper::payment).toList(), s.getCredited(),
            s.getIsrWithheld(), s.getItbisWithheld(), r.getIsrWithholdable(), r.getItbisWithholdable(),
            s.getOpeningBalance(), r.getLastReminderOn().isEmpty() ? null : r.getLastReminderOn());
    }

    public static ReminderScheduleBody schedule(ReminderScheduleResponse r) {
        return new ReminderScheduleBody(r.getDaysList(), r.getIncluded());
    }

    public static SentReminderBody reminded(SendCollectionReminderResponse r) {
        return new SentReminderBody(r.getRecipientEmail(), r.getDocuments(), r.getTotal(), r.getSentOn());
    }

    public static RegisteredPaymentBody registered(RegisterPaymentResponse r) {
        return new RegisteredPaymentBody(payment(r.getPayment()), r.getBalance(), paymentStatus(r.getPaymentStatus()),
            r.getInvoiceVersion(), r.getIsrWithheld(), r.getItbisWithheld());
    }

    private static ReceivableListItemBody listItem(ReceivableSummary s) {
        return new ReceivableListItemBody(s.getInvoiceId(), s.getInvoiceNumber(), s.getNcf(), s.getCustomerId(),
            s.getCustomerName(), s.getIssueDate(), s.getDueDate(), s.getTotal(), s.getCollected(), s.getBalance(),
            paymentStatus(s.getPaymentStatus()), s.getDaysOverdue(), s.getCredited(), s.getOpeningBalance());
    }

    /** Sin método, el cliente entregó solo la constancia de retención: no entró dinero. */
    private static PaymentBody payment(Payment p) {
        return new PaymentBody(p.getId(), p.getNumber(), p.getAmount(), p.getPaymentDate(),
            p.getMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED ? null : domainName(p.getMethod(), METHOD),
            emptyToNull(p.getReference()), emptyToNull(p.getNotes()), p.getCreatedBy(),
            p.hasCreatedAt() ? instant(p.getCreatedAt()) : null, p.getIsrWithheld(), p.getItbisWithheld(),
            p.getReceived(), null);
    }

    /** Una cuenta por cobrar siempre está emitida: tiene estado de pago. */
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
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Billing Service no reconocida").asRuntimeException();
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
