package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.canonicalUuid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.date;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.timestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.uuid;
import static com.sanigest.billing.utils.Texts.blankToNull;

import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.RecurrenceFrequency;
import com.sanigest.billing.enums.RecurringInvoiceStatus;
import com.sanigest.billing.policy.RecurringInvoicePolicy;
import com.sanigest.billing.service.RecurringInvoiceService;
import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceInput;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceSummary;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the recurring invoices gRPC contract and the domain, with the form rules of {@link InvoiceGrpcMapper}. */
@Component
public class RecurringInvoiceGrpcMapper {

    private static final String STATUS = "RECURRING_INVOICE_STATUS_";
    private static final String FREQUENCY = "RECURRENCE_FREQUENCY_";

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RecurringInvoiceCommand toCommand(RecurringInvoiceInput input) {
        if (input.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var values = new RecurringInvoiceCommand(input.getCompanyId(), uuid(input.getCustomerId(), "customerId", errors),
            toDomain(RecurrenceFrequency.class, input.getFrequency(), FREQUENCY, null, "frequency", errors),
            date(input.getNextDate(), "nextDate", errors), date(input.getEndDate(), "endDate", errors),
            input.getCreditDays(), blankToNull(input.getNotes()), InvoiceGrpcMapper.lines(input.getLinesList(), errors),
            InvoiceGrpcMapper.incomeType(input.getIncomeType(), errors));
        RecurringInvoicePolicy.validate(values, errors);
        throwIfInvalid(errors);
        return values;
    }

    public UUID toIdempotencyKey(String value) {
        var errors = new ValidationErrors();
        UUID key = uuid(value, "idempotencyKey", errors);
        if (key == null) errors.reject("idempotencyKey", "Es obligatorio");
        throwIfInvalid(errors);
        return key;
    }

    /** An id that is not a UUID does not identify any: NOT_FOUND. */
    public UUID toId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, RecurringInvoiceService.NOT_FOUND);
        return id;
    }

    /** Only {@code PAUSED} and {@code ACTIVE} are accepted: the user does not choose {@code FINISHED}. */
    public boolean toPaused(ChangeRecurringInvoiceStatusRequest request) {
        return switch (request.getStatus()) {
            case RECURRING_INVOICE_STATUS_PAUSED -> true;
            case RECURRING_INVOICE_STATUS_ACTIVE -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "status: Debe ser ACTIVE o PAUSED");
        };
    }

    public RecurringInvoiceQuery toQuery(ListRecurringInvoicesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > InvoiceQuery.MAX_PAGE) {
            errors.reject("page", "Debe estar entre 0 y " + InvoiceQuery.MAX_PAGE);
        }
        int size = request.getSize() == 0 ? InvoiceQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > InvoiceQuery.MAX_SIZE) {
            errors.reject("size", "Debe estar entre 1 y " + InvoiceQuery.MAX_SIZE);
        }
        String text = request.getQuery().strip();
        if (text.length() > InvoiceQuery.MAX_TEXT) {
            errors.reject("query", "Debe tener como máximo " + InvoiceQuery.MAX_TEXT + " caracteres");
        }
        var status = toDomain(RecurringInvoiceStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new RecurringInvoiceQuery(request.getCompanyId(), request.getPage(), size, text, status);
    }

    public RecurringInvoiceResponse toResponse(RecurringInvoice r) {
        return RecurringInvoiceResponse.newBuilder()
            .setId(r.getId().toString()).setCompanyId(r.getCompanyId()).setStatus(status(r))
            .setCustomerId(r.getCustomerId().toString()).setCustomerName(r.getCustomerName())
            .setCustomerTaxId(orEmpty(r.getCustomerTaxId())).setFrequency(frequency(r)).setNextDate(nextDate(r))
            .setEndDate(r.getEndDate() == null ? "" : r.getEndDate().toString()).setCreditDays(r.getCreditDays())
            .setNotes(orEmpty(r.getNotes())).setIncomeType(InvoiceGrpcMapper.incomeType(r.getIncomeType()))
            .addAllLines(r.getLines().stream().map(InvoiceGrpcMapper::line).toList())
            .setSubtotal(money(r.getSubtotal())).setDiscount(money(r.getDiscount())).setItbis(money(r.getItbis()))
            .setTotal(money(r.getTotal()))
            .setLastInvoiceId(r.getLastInvoiceId() == null ? "" : r.getLastInvoiceId().toString())
            .setLastInvoiceNumber(orEmpty(r.getLastInvoiceNumber()))
            .setVersion(r.getVersion()).setCreatedAt(timestamp(r.getCreatedAt())).setUpdatedAt(timestamp(r.getUpdatedAt()))
            .build();
    }

    public RecurringInvoiceSummary toSummary(RecurringInvoice r) {
        return RecurringInvoiceSummary.newBuilder().setId(r.getId().toString()).setStatus(status(r))
            .setCustomerName(r.getCustomerName()).setFrequency(frequency(r)).setNextDate(nextDate(r))
            .setTotal(money(r.getTotal())).build();
    }

    public ListRecurringInvoicesResponse toListResponse(PageResult<RecurringInvoiceSummary> page) {
        return ListRecurringInvoicesResponse.newBuilder().addAllRecurringInvoices(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private static String nextDate(RecurringInvoice r) {
        return r.getStatus() == RecurringInvoiceStatus.FINISHED ? "" : r.getNextDate().toString();
    }

    private static com.sanigest.contract.billing.v1.RecurringInvoiceStatus status(RecurringInvoice r) {
        return proto(com.sanigest.contract.billing.v1.RecurringInvoiceStatus.class, STATUS, r.getStatus());
    }

    private static com.sanigest.contract.billing.v1.RecurrenceFrequency frequency(RecurringInvoice r) {
        return proto(com.sanigest.contract.billing.v1.RecurrenceFrequency.class, FREQUENCY, r.getFrequency());
    }
}
