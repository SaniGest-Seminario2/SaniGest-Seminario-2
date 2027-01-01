package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDate;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDecimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.paymentStatus;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toTimestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseUuid;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.page.CustomerAgingPage;
import com.sanigest.billing.dtos.page.ReceivablePage;
import com.sanigest.billing.dtos.query.CustomerPaymentsQuery;
import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.result.PaymentResult;
import com.sanigest.billing.dtos.summary.AgingBalances;
import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.dtos.summary.ReceivableTotals;
import com.sanigest.billing.dtos.view.CustomerPayment;
import com.sanigest.billing.dtos.view.ReceivableDetail;
import com.sanigest.billing.dtos.view.ReminderSchedule;
import com.sanigest.billing.dtos.view.SentReminder;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.filter.ReceivableAging;
import com.sanigest.billing.enums.filter.ReceivableStatusFilter;
import com.sanigest.billing.enums.sort.ReceivableSort;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.ReceivableErrors;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.contract.billing.v1.AgingAmounts;
import com.sanigest.contract.billing.v1.CustomerAgingRow;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsRequest;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableSummary;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.contract.billing.v1.ReminderScheduleResponse;
import com.sanigest.contract.billing.v1.SendCollectionReminderResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Translates between the accounts receivable gRPC contract and the domain, with the same form rules as
 * {@link InvoiceGrpcMapper} (canonical UUID, dates YYYY-MM-DD, decimals without sign or exponent, prefixed enums) and
 * then {@link PaymentPolicy}. A single INVALID_ARGUMENT with all the errors ({@code campo: mensaje; ...}).
 */
@Component
public class ReceivableGrpcMapper {

    private static final String STATUS_FILTER = "RECEIVABLE_STATUS_FILTER_";
    private static final String AGING = "RECEIVABLE_AGING_";
    private static final String SORT = "RECEIVABLE_SORT_";
    private static final String METHOD = "PAYMENT_METHOD_";

    private final BusinessCalendar calendar;

    public ReceivableGrpcMapper(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    /** "Today" is fixed here, once per request: the same one for filtering, adding up and calculating {@code days_overdue}. */
    public ReceivableQuery toQuery(ListReceivablesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        int size = validatePage(request.getPage(), request.getSize(), errors);
        String text = request.getQuery().strip();
        if (text.length() > MAX_TEXT) errors.reject("query", "maxCharacters(max=" + MAX_TEXT + ")");
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        UUID customerId = parseUuid(request.getCustomerId(), "customerId", errors);
        var query = new ReceivableQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(ReceivableStatusFilter.class, request.getStatus(), STATUS_FILTER, null, "status", errors),
            toDomain(ReceivableAging.class, request.getAging(), AGING, null, "aging", errors),
            customerId, from, to, request.getIncludePaid(),
            toDomain(ReceivableSort.class, request.getSort(), SORT, ReceivableSort.DUE_DATE_ASC, "sort", errors),
            calendar.today());
        throwIfInvalid(errors);
        return query;
    }

    public CustomerPaymentsQuery toQuery(ListCustomerPaymentsRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        int size = validatePage(request.getPage(), request.getSize(), errors);
        UUID customerId = parseUuid(request.getCustomerId(), "customerId", errors);
        if (request.getCustomerId().isBlank()) errors.reject("customerId", "required");
        throwIfInvalid(errors);
        return new CustomerPaymentsQuery(request.getCompanyId(), customerId, request.getPage(), size);
    }

    /** @return the size of the page, the default one if it did not come */
    private static int validatePage(int page, int requestedSize, ValidationErrors errors) {
        if (page < 0 || page > MAX_PAGE) errors.reject("page", "between(min=0|max=" + MAX_PAGE + ")");
        int size = requestedSize == 0 ? DEFAULT_SIZE : requestedSize;
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "between(min=1|max=" + MAX_SIZE + ")");
        return size;
    }

    /** Between 1 and {@code MAX_SIZE} customers: those of one page of the list. */
    public List<UUID> toCustomerIds(GetCustomerBalancesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        int count = request.getCustomerIdsCount();
        if (count < 1 || count > MAX_SIZE) {
            errors.reject("customerIds", "itemsBetween(min=1|max=" + MAX_SIZE + ")");
            throwIfInvalid(errors);
        }
        var ids = new ArrayList<UUID>();
        for (String value : request.getCustomerIdsList()) {
            UUID id = parseUuid(value, "customerIds", errors);
            if (id == null && !errors.hasErrors()) errors.reject("customerIds", "invalidUuid");
            if (errors.hasErrors()) break;
            ids.add(id);
        }
        throwIfInvalid(errors);
        return ids;
    }

    public CustomerBalancesResponse toBalancesResponse(List<CustomerBalance> balances) {
        var response = CustomerBalancesResponse.newBuilder();
        for (var customerBalance : balances) {
            response.addBalances(com.sanigest.contract.billing.v1.CustomerBalance.newBuilder()
                .setCustomerId(customerBalance.customerId().toString())
                .setOutstanding(formatMoney(customerBalance.outstanding())));
        }
        return response.build();
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RegisterPaymentCommand toCommand(RegisterPaymentRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID invoiceId = toInvoiceId(request.getInvoiceId());
        var errors = new ValidationErrors();
        var command = new RegisterPaymentCommand(request.getCompanyId(), invoiceId,
            parseDecimal(request.getAmount(), "amount", errors),
            parseDate(request.getPaymentDate(), "paymentDate", errors),
            toDomain(PaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            parseUuid(request.getAccountId(), "account", errors),
            blankToNull(request.getReference()),
            blankToNull(request.getNotes()),
            request.getInvoiceVersion(),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            parseDecimal(request.getIsrWithheld(), "isrWithheld", errors),
            parseDecimal(request.getItbisWithheld(), "itbisWithheld", errors));
        PaymentPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].campo: mensaje; ...} */
    public List<OpeningReceivable> toOpeningReceivables(ImportOpeningReceivablesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return ImportRows.map(request.getRowsList(), row -> {
            var errors = new ValidationErrors();
            var opening = new OpeningReceivable(row.getCustomerTaxId(), row.getCustomerName(), row.getNumber(),
                parseDate(row.getIssueDate(), "issueDate", errors), parseDate(row.getDueDate(), "dueDate", errors),
                parseDecimal(row.getBalance(), "balance", errors), parseDecimal(row.getItbis(), "itbis", errors));
            throwIfInvalid(errors);
            return opening;
        });
    }

    public ImportOpeningReceivablesResponse toResponse(ImportResult result) {
        return ImportOpeningReceivablesResponse.newBuilder().setNewCount(result.newCount())
            .addAllExistingRows(result.existing()).build();
    }

    /** An id that is not a canonical UUID does not identify any receivable: NOT_FOUND. */
    public UUID toInvoiceId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : parseUuid(value, "invoiceId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, ReceivableErrors.NOT_FOUND);
        return id;
    }

    /** Same page rules as the list; without other filters: the open receivables. */
    public ReceivableQuery toQuery(ListReceivablesByCustomerRequest request) {
        return toQuery(ListReceivablesRequest.newBuilder().setCompanyId(request.getCompanyId()).setPage(request.getPage())
            .setSize(request.getSize()).build());
    }

    public ListReceivablesByCustomerResponse toResponse(CustomerAgingPage result) {
        var page = result.page();
        var response = ListReceivablesByCustomerResponse.newBuilder()
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(toAmounts(result.totals()))
            .setAsOf(result.asOf().toString());
        page.items().forEach(row -> response.addCustomers(CustomerAgingRow.newBuilder()
            .setCustomerId(row.customerId().toString()).setCustomerName(row.customerName())
            .setAmounts(toAmounts(row.balances()))));
        return response.build();
    }

    private static AgingAmounts toAmounts(AgingBalances agingBalances) {
        return AgingAmounts.newBuilder().setOutstanding(formatMoney(agingBalances.outstanding()))
            .setOverdue(formatMoney(agingBalances.overdue()))
            .setCurrent(formatMoney(agingBalances.current())).setD130(formatMoney(agingBalances.d1To30()))
            .setD3160(formatMoney(agingBalances.d31To60()))
            .setD6190(formatMoney(agingBalances.d61To90())).setD90Plus(formatMoney(agingBalances.d90Plus())).build();
    }

    public ReceivableSummary toSummary(Invoice invoice, LocalDate today) {
        return ReceivableSummary.newBuilder()
            .setInvoiceId(invoice.getId().toString())
            .setInvoiceNumber(invoice.getNumber())
            .setNcf(orEmpty(invoice.getNcf()))
            .setCustomerId(invoice.getCustomerId().toString())
            .setCustomerName(invoice.getCustomerName())
            .setIssueDate(invoice.getIssueDate().toString())
            .setDueDate(invoice.getDueDate().toString())
            .setTotal(formatMoney(invoice.getTotal()))
            .setCollected(formatMoney(invoice.getCollected()))
            .setCredited(formatMoney(invoice.getCredited()))
            .setIsrWithheld(formatMoney(invoice.getIsrWithheld()))
            .setItbisWithheld(formatMoney(invoice.getItbisWithheld()))
            .setBalance(formatMoney(invoice.getBalance()))
            .setPaymentStatus(paymentStatus(invoice))
            .setOpeningBalance(invoice.isOpeningBalance())
            .setDaysOverdue(invoice.getBalance()
                .signum() > 0 ? BusinessCalendar.daysOverdue(invoice.getDueDate(), today) : 0)
            .build();
    }

    public ListReceivablesResponse toListResponse(ReceivablePage<ReceivableSummary> result) {
        var page = result.page();
        ReceivableTotals receivableTotals = result.totals();
        return ListReceivablesResponse.newBuilder()
            .addAllReceivables(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.billing.v1.ReceivableTotals.newBuilder()
                .setOutstanding(formatMoney(receivableTotals.outstanding()))
                .setOverdue(formatMoney(receivableTotals.overdue()))
                .setCurrent(formatMoney(receivableTotals.current()))
                .setD130(formatMoney(receivableTotals.d1To30()))
                .setD3160(formatMoney(receivableTotals.d31To60()))
                .setD6190(formatMoney(receivableTotals.d61To90()))
                .setD90Plus(formatMoney(receivableTotals.d90Plus()))
                .setCollectedInRange(formatMoney(receivableTotals.collectedInRange())))
            .build();
    }

    public ListCustomerPaymentsResponse toResponse(PageResult<CustomerPayment> result) {
        var response = ListCustomerPaymentsResponse.newBuilder()
            .setPage(InvoicePageInfo.newBuilder().setPage(result.page()).setSize(result.size())
                .setTotalElements(result.totalElements()).setTotalPages(result.totalPages()));
        result.items().forEach(item -> response.addPayments(com.sanigest.contract.billing.v1.CustomerPayment.newBuilder()
            .setPayment(toPayment(item.payment())).setInvoiceId(item.payment().getInvoiceId().toString())
            .setInvoiceNumber(item.invoiceNumber())));
        return response.build();
    }

    public ReceivableResponse toResponse(ReceivableDetail detail) {
        var builder = ReceivableResponse.newBuilder()
            .setReceivable(toSummary(detail.invoice(), detail.today()))
            .setInvoiceVersion(detail.invoice().getVersion())
            .setIsrWithholdable(formatMoney(detail.withholdable().isr()))
            .setItbisWithholdable(formatMoney(detail.withholdable().itbis()));
        if (detail.lastReminderOn() != null) builder.setLastReminderOn(detail.lastReminderOn().toString());
        detail.payments().forEach(payment -> builder.addPayments(toPayment(payment)));
        return builder.build();
    }

    public ReminderScheduleResponse toResponse(ReminderSchedule schedule) {
        return ReminderScheduleResponse.newBuilder().addAllDays(schedule.days()).setIncluded(schedule.included()).build();
    }

    public SendCollectionReminderResponse toResponse(SentReminder sent) {
        return SendCollectionReminderResponse.newBuilder().setRecipientEmail(sent.recipientEmail())
            .setDocuments(sent.documents()).setTotal(formatMoney(sent.total())).setSentOn(sent.sentOn().toString())
            .build();
    }

    public RegisterPaymentResponse toResponse(PaymentResult result) {
        var invoice = result.invoice();
        return RegisterPaymentResponse.newBuilder()
            .setPayment(toPayment(result.payment()))
            .setBalance(formatMoney(invoice.getBalance()))
            .setPaymentStatus(paymentStatus(invoice))
            .setInvoiceVersion(invoice.getVersion())
            .setIsrWithheld(formatMoney(invoice.getIsrWithheld()))
            .setItbisWithheld(formatMoney(invoice.getItbisWithheld()))
            .build();
    }

    private static com.sanigest.contract.billing.v1.Payment toPayment(Payment payment) {
        var builder = com.sanigest.contract.billing.v1.Payment.newBuilder()
            .setId(payment.getId().toString())
            .setNumber(payment.getNumber())
            .setAmount(formatMoney(payment.getAmount()))
            .setPaymentDate(payment.getPaymentDate().toString())
            .setIsrWithheld(formatMoney(payment.getIsrWithheld()))
            .setItbisWithheld(formatMoney(payment.getItbisWithheld()))
            .setReceived(formatMoney(payment.getReceived()))
            .setReference(orEmpty(payment.getReference()))
            .setNotes(orEmpty(payment.getNotes()))
            .setCreatedBy(payment.getCreatedByName());
        if (payment.getMethod() != null) {
            builder.setMethod(toProto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD,
                payment.getMethod()));
        }
        if (payment.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(payment.getCreatedAt()));
        return builder.build();
    }

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_TEXT = 100;
}
