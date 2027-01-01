package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.canonicalUuid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDate;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toTimestamp;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseUuid;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.query.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.status.RecurringInvoiceStatus;
import com.sanigest.billing.enums.type.RecurrenceFrequency;
import com.sanigest.billing.exceptions.RecurringInvoiceErrors;
import com.sanigest.billing.policy.RecurringInvoicePolicy;
import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceInput;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceSummary;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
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
        var values = new RecurringInvoiceCommand(input.getCompanyId(),
            parseUuid(input.getCustomerId(), "customerId", errors),
            toDomain(RecurrenceFrequency.class, input.getFrequency(), FREQUENCY, null, "frequency", errors),
            parseDate(input.getNextDate(), "nextDate", errors), parseDate(input.getEndDate(), "endDate", errors),
            input.getCreditDays(), blankToNull(input.getNotes()),
            InvoiceGrpcMapper.toLines(input.getLinesList(), errors),
            InvoiceGrpcMapper.incomeType(input.getIncomeType(), errors));
        RecurringInvoicePolicy.validate(values, errors);
        throwIfInvalid(errors);
        return values;
    }

    public UUID toIdempotencyKey(String value) {
        var errors = new ValidationErrors();
        UUID key = parseUuid(value, "idempotencyKey", errors);
        if (key == null) errors.reject("idempotencyKey", "required");
        throwIfInvalid(errors);
        return key;
    }

    /** An id that is not a UUID does not identify any: NOT_FOUND. */
    public UUID toId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, RecurringInvoiceErrors.NOT_FOUND);
        return id;
    }

    /** Only {@code PAUSED} and {@code ACTIVE} are accepted: the user does not choose {@code FINISHED}. */
    public boolean toPaused(ChangeRecurringInvoiceStatusRequest request) {
        return switch (request.getStatus()) {
            case RECURRING_INVOICE_STATUS_PAUSED -> true;
            case RECURRING_INVOICE_STATUS_ACTIVE -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "status: statusActiveOrPaused");
        };
    }

    public RecurringInvoiceQuery toQuery(ListRecurringInvoicesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > InvoiceQuery.MAX_PAGE) {
            errors.reject("page", "between(min=0|max=" + InvoiceQuery.MAX_PAGE + ")");
        }
        int size = request.getSize() == 0 ? InvoiceQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > InvoiceQuery.MAX_SIZE) {
            errors.reject("size", "between(min=1|max=" + InvoiceQuery.MAX_SIZE + ")");
        }
        String text = request.getQuery().strip();
        if (text.length() > InvoiceQuery.MAX_TEXT) {
            errors.reject("query", "maxCharacters(max=" + InvoiceQuery.MAX_TEXT + ")");
        }
        var status = toDomain(RecurringInvoiceStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new RecurringInvoiceQuery(request.getCompanyId(), request.getPage(), size, text, status);
    }

    public RecurringInvoiceResponse toResponse(RecurringInvoice recurringInvoice) {
        return RecurringInvoiceResponse.newBuilder()
            .setId(recurringInvoice.getId().toString()).setCompanyId(recurringInvoice.getCompanyId())
            .setStatus(toStatus(recurringInvoice))
            .setCustomerId(recurringInvoice.getCustomerId().toString())
            .setCustomerName(recurringInvoice.getCustomerName())
            .setCustomerTaxId(orEmpty(recurringInvoice.getCustomerTaxId())).setFrequency(toFrequency(recurringInvoice))
            .setNextDate(nextDate(recurringInvoice))
            .setEndDate(recurringInvoice.getEndDate() == null ? "" : recurringInvoice.getEndDate().toString())
            .setCreditDays(recurringInvoice.getCreditDays())
            .setNotes(orEmpty(recurringInvoice.getNotes()))
            .setIncomeType(InvoiceGrpcMapper.incomeType(recurringInvoice.getIncomeType()))
            .addAllLines(recurringInvoice.getLines().stream().map(InvoiceGrpcMapper::toLine).toList())
            .setSubtotal(formatMoney(recurringInvoice.getSubtotal()))
            .setDiscount(formatMoney(recurringInvoice.getDiscount())).setItbis(formatMoney(recurringInvoice.getItbis()))
            .setTotal(formatMoney(recurringInvoice.getTotal()))
            .setLastInvoiceId(recurringInvoice.getLastInvoiceId() == null ? "" : recurringInvoice.getLastInvoiceId()
                .toString())
            .setLastInvoiceNumber(orEmpty(recurringInvoice.getLastInvoiceNumber()))
            .setVersion(recurringInvoice.getVersion()).setCreatedAt(toTimestamp(recurringInvoice.getCreatedAt()))
            .setUpdatedAt(toTimestamp(recurringInvoice.getUpdatedAt()))
            .build();
    }

    public RecurringInvoiceSummary toSummary(RecurringInvoice recurringInvoice) {
        return RecurringInvoiceSummary.newBuilder().setId(recurringInvoice.getId().toString())
            .setStatus(toStatus(recurringInvoice))
            .setCustomerName(recurringInvoice.getCustomerName()).setFrequency(toFrequency(recurringInvoice))
            .setNextDate(nextDate(recurringInvoice))
            .setTotal(formatMoney(recurringInvoice.getTotal())).build();
    }

    public ListRecurringInvoicesResponse toListResponse(PageResult<RecurringInvoiceSummary> page) {
        return ListRecurringInvoicesResponse.newBuilder().addAllRecurringInvoices(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private static String nextDate(RecurringInvoice recurringInvoice) {
        return recurringInvoice.getStatus() == RecurringInvoiceStatus.FINISHED ? "" : recurringInvoice.getNextDate()
            .toString();
    }

    private static com.sanigest.contract.billing.v1.RecurringInvoiceStatus toStatus(RecurringInvoice recurringInvoice) {
        return toProto(com.sanigest.contract.billing.v1.RecurringInvoiceStatus.class, STATUS,
            recurringInvoice.getStatus());
    }

    private static com.sanigest.contract.billing.v1.RecurrenceFrequency toFrequency(RecurringInvoice recurringInvoice) {
        return toProto(com.sanigest.contract.billing.v1.RecurrenceFrequency.class, FREQUENCY,
            recurringInvoice.getFrequency());
    }
}
