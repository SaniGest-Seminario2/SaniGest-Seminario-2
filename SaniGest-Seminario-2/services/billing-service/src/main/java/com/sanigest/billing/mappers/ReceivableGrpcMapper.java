package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.date;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.decimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.paymentStatus;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.timestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.uuid;
import static com.sanigest.billing.utils.Texts.blankToNull;

import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.AgingBalances;
import com.sanigest.billing.dtos.CustomerAgingPage;
import com.sanigest.billing.dtos.CustomerBalance;
import com.sanigest.billing.dtos.ImportResult;
import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.billing.dtos.PaymentResult;
import com.sanigest.billing.dtos.ReceivableDetail;
import com.sanigest.billing.dtos.ReceivablePage;
import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.ReceivableTotals;
import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.dtos.ReminderSchedule;
import com.sanigest.billing.dtos.SentReminder;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.enums.ReceivableAging;
import com.sanigest.billing.enums.ReceivableSort;
import com.sanigest.billing.enums.ReceivableStatusFilter;
import com.sanigest.billing.policy.PaymentPolicy;
import com.sanigest.billing.service.ReceivableService;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.AgingAmounts;
import com.sanigest.contract.billing.v1.CustomerAgingRow;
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
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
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
        if (request.getPage() < 0 || request.getPage() > MAX_PAGE) {
            errors.reject("page", "Debe estar entre 0 y " + MAX_PAGE);
        }
        int size = request.getSize() == 0 ? DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "Debe estar entre 1 y " + MAX_SIZE);
        String text = request.getQuery().strip();
        if (text.length() > MAX_TEXT) errors.reject("query", "Debe tener como máximo " + MAX_TEXT + " caracteres");
        LocalDate from = date(request.getFrom(), "from", errors);
        LocalDate to = date(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "Debe ser anterior o igual a to");
        UUID customerId = uuid(request.getCustomerId(), "customerId", errors);
        var query = new ReceivableQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(ReceivableStatusFilter.class, request.getStatus(), STATUS_FILTER, null, "status", errors),
            toDomain(ReceivableAging.class, request.getAging(), AGING, null, "aging", errors),
            customerId, from, to, request.getIncludePaid(),
            toDomain(ReceivableSort.class, request.getSort(), SORT, ReceivableSort.DUE_DATE_ASC, "sort", errors),
            calendar.today());
        throwIfInvalid(errors);
        return query;
    }

    /** Between 1 and {@code MAX_SIZE} customers: those of one page of the list. */
    public List<UUID> toCustomerIds(GetCustomerBalancesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        int count = request.getCustomerIdsCount();
        if (count < 1 || count > MAX_SIZE) {
            errors.reject("customerIds", "Debe tener entre 1 y " + MAX_SIZE + " elementos");
            throwIfInvalid(errors);
        }
        var ids = new ArrayList<UUID>();
        for (String value : request.getCustomerIdsList()) {
            UUID id = uuid(value, "customerIds", errors);
            if (id == null && !errors.hasErrors()) errors.reject("customerIds", "Debe ser un UUID válido");
            if (errors.hasErrors()) break;
            ids.add(id);
        }
        throwIfInvalid(errors);
        return ids;
    }

    public CustomerBalancesResponse toBalancesResponse(List<CustomerBalance> balances) {
        var response = CustomerBalancesResponse.newBuilder();
        for (var b : balances) {
            response.addBalances(com.sanigest.contract.billing.v1.CustomerBalance.newBuilder()
                .setCustomerId(b.customerId().toString()).setOutstanding(money(b.outstanding())));
        }
        return response.build();
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RegisterPaymentCommand toCommand(RegisterPaymentRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID invoiceId = toInvoiceId(request.getInvoiceId());
        var errors = new ValidationErrors();
        var command = new RegisterPaymentCommand(request.getCompanyId(), invoiceId,
            decimal(request.getAmount(), "amount", errors),
            date(request.getPaymentDate(), "paymentDate", errors),
            toDomain(PaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            uuid(request.getAccountId(), "account", errors),
            blankToNull(request.getReference()),
            blankToNull(request.getNotes()),
            request.getInvoiceVersion(),
            uuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            decimal(request.getIsrWithheld(), "isrWithheld", errors),
            decimal(request.getItbisWithheld(), "itbisWithheld", errors));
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
                date(row.getIssueDate(), "issueDate", errors), date(row.getDueDate(), "dueDate", errors),
                decimal(row.getBalance(), "balance", errors), decimal(row.getItbis(), "itbis", errors));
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
        UUID id = value == null || value.isBlank() ? null : uuid(value, "invoiceId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, ReceivableService.NOT_FOUND);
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
            .setSummary(amounts(result.totals()))
            .setAsOf(result.asOf().toString());
        page.items().forEach(row -> response.addCustomers(CustomerAgingRow.newBuilder()
            .setCustomerId(row.customerId().toString()).setCustomerName(row.customerName())
            .setAmounts(amounts(row.balances()))));
        return response.build();
    }

    private static AgingAmounts amounts(AgingBalances b) {
        return AgingAmounts.newBuilder().setOutstanding(money(b.outstanding())).setOverdue(money(b.overdue()))
            .setCurrent(money(b.current())).setD130(money(b.d1To30())).setD3160(money(b.d31To60()))
            .setD6190(money(b.d61To90())).setD90Plus(money(b.d90Plus())).build();
    }

    public ReceivableSummary toSummary(Invoice i, LocalDate today) {
        return ReceivableSummary.newBuilder()
            .setInvoiceId(i.getId().toString())
            .setInvoiceNumber(i.getNumber())
            .setNcf(orEmpty(i.getNcf()))
            .setCustomerId(i.getCustomerId().toString())
            .setCustomerName(i.getCustomerName())
            .setIssueDate(i.getIssueDate().toString())
            .setDueDate(i.getDueDate().toString())
            .setTotal(money(i.getTotal()))
            .setCollected(money(i.getCollected()))
            .setCredited(money(i.getCredited()))
            .setIsrWithheld(money(i.getIsrWithheld()))
            .setItbisWithheld(money(i.getItbisWithheld()))
            .setBalance(money(i.getBalance()))
            .setPaymentStatus(paymentStatus(i))
            .setOpeningBalance(i.isOpeningBalance())
            .setDaysOverdue(i.getBalance().signum() > 0 ? BusinessCalendar.daysOverdue(i.getDueDate(), today) : 0)
            .build();
    }

    public ListReceivablesResponse toListResponse(ReceivablePage<ReceivableSummary> result) {
        var page = result.page();
        ReceivableTotals t = result.totals();
        return ListReceivablesResponse.newBuilder()
            .addAllReceivables(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.billing.v1.ReceivableTotals.newBuilder()
                .setOutstanding(money(t.outstanding()))
                .setOverdue(money(t.overdue()))
                .setCurrent(money(t.current()))
                .setD130(money(t.d1To30()))
                .setD3160(money(t.d31To60()))
                .setD6190(money(t.d61To90()))
                .setD90Plus(money(t.d90Plus()))
                .setCollectedInRange(money(t.collectedInRange())))
            .build();
    }

    public ReceivableResponse toResponse(ReceivableDetail detail) {
        var builder = ReceivableResponse.newBuilder()
            .setReceivable(toSummary(detail.invoice(), detail.today()))
            .setInvoiceVersion(detail.invoice().getVersion())
            .setIsrWithholdable(money(detail.withholdable().isr()))
            .setItbisWithholdable(money(detail.withholdable().itbis()));
        if (detail.lastReminderOn() != null) builder.setLastReminderOn(detail.lastReminderOn().toString());
        detail.payments().forEach(p -> builder.addPayments(payment(p)));
        return builder.build();
    }

    public ReminderScheduleResponse toResponse(ReminderSchedule schedule) {
        return ReminderScheduleResponse.newBuilder().addAllDays(schedule.days()).setIncluded(schedule.included()).build();
    }

    public SendCollectionReminderResponse toResponse(SentReminder sent) {
        return SendCollectionReminderResponse.newBuilder().setRecipientEmail(sent.recipientEmail())
            .setDocuments(sent.documents()).setTotal(money(sent.total())).setSentOn(sent.sentOn().toString()).build();
    }

    public RegisterPaymentResponse toResponse(PaymentResult result) {
        var invoice = result.invoice();
        return RegisterPaymentResponse.newBuilder()
            .setPayment(payment(result.payment()))
            .setBalance(money(invoice.getBalance()))
            .setPaymentStatus(paymentStatus(invoice))
            .setInvoiceVersion(invoice.getVersion())
            .setIsrWithheld(money(invoice.getIsrWithheld()))
            .setItbisWithheld(money(invoice.getItbisWithheld()))
            .build();
    }

    private static com.sanigest.contract.billing.v1.Payment payment(Payment p) {
        var builder = com.sanigest.contract.billing.v1.Payment.newBuilder()
            .setId(p.getId().toString())
            .setNumber(p.getNumber())
            .setAmount(money(p.getAmount()))
            .setPaymentDate(p.getPaymentDate().toString())
            .setIsrWithheld(money(p.getIsrWithheld()))
            .setItbisWithheld(money(p.getItbisWithheld()))
            .setReceived(money(p.getReceived()))
            .setReference(orEmpty(p.getReference()))
            .setNotes(orEmpty(p.getNotes()))
            .setCreatedBy(p.getCreatedByName());
        if (p.getMethod() != null) {
            builder.setMethod(proto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD, p.getMethod()));
        }
        if (p.getCreatedAt() != null) builder.setCreatedAt(timestamp(p.getCreatedAt()));
        return builder.build();
    }

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_TEXT = 100;
}
