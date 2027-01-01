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

import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.query.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.policy.QuotePolicy;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteInput;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteSummary;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the quotes gRPC contract and the domain, with the form rules of {@link InvoiceGrpcMapper}. */
@Component
public class QuoteGrpcMapper {

    private static final String STATUS = "QUOTE_STATUS_";

    private final BusinessCalendar calendar;

    public QuoteGrpcMapper(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public QuoteCommand toCommand(QuoteInput input) {
        if (input.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var values = new QuoteCommand(input.getCompanyId(), parseUuid(input.getCustomerId(), "customerId", errors),
            parseDate(input.getValidUntil(), "validUntil", errors), blankToNull(input.getNotes()),
            InvoiceGrpcMapper.toLines(input.getLinesList(), errors));
        QuotePolicy.validate(values, errors);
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

    /** An id that is not a UUID does not identify any quote: NOT_FOUND. */
    public UUID toQuoteId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, QuoteErrors.NOT_FOUND);
        return id;
    }

    /** Only {@code REJECTED} and {@code OPEN} are accepted: the user does not choose the other statuses. */
    public boolean toRejected(ChangeQuoteStatusRequest request) {
        return switch (request.getStatus()) {
            case QUOTE_STATUS_REJECTED -> true;
            case QUOTE_STATUS_OPEN -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "status: statusOpenOrRejected");
        };
    }

    public QuoteQuery toQuery(ListQuotesRequest request) {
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
        var status = toDomain(QuoteStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new QuoteQuery(request.getCompanyId(), request.getPage(), size, text, status, calendar.today());
    }

    public QuoteResponse toResponse(Quote quote) {
        return QuoteResponse.newBuilder()
            .setId(quote.getId().toString()).setCompanyId(quote.getCompanyId()).setNumber(quote.getNumber())
            .setStatus(toStatus(quote))
            .setCustomerId(quote.getCustomerId().toString()).setCustomerName(quote.getCustomerName())
            .setCustomerTaxId(orEmpty(quote.getCustomerTaxId()))
            .setIssueDate(quote.getIssueDate().toString()).setValidUntil(quote.getValidUntil().toString())
            .setNotes(orEmpty(quote.getNotes()))
            .addAllLines(quote.getLines().stream().map(InvoiceGrpcMapper::toLine).toList())
            .setSubtotal(formatMoney(quote.getSubtotal())).setDiscount(formatMoney(quote.getDiscount()))
            .setItbis(formatMoney(quote.getItbis()))
            .setTotal(formatMoney(quote.getTotal()))
            .setInvoiceId(quote.getInvoiceId() == null ? "" : quote.getInvoiceId().toString())
            .setInvoiceNumber(orEmpty(quote.getInvoiceNumber()))
            .setVersion(quote.getVersion()).setCreatedAt(toTimestamp(quote.getCreatedAt()))
            .setUpdatedAt(toTimestamp(quote.getUpdatedAt()))
            .build();
    }

    public QuoteSummary toSummary(Quote quote) {
        return QuoteSummary.newBuilder().setId(quote.getId().toString()).setNumber(quote.getNumber())
            .setStatus(toStatus(quote))
            .setCustomerName(quote.getCustomerName()).setIssueDate(quote.getIssueDate().toString())
            .setValidUntil(quote.getValidUntil().toString()).setTotal(formatMoney(quote.getTotal())).build();
    }

    public ListQuotesResponse toListResponse(PageResult<QuoteSummary> page) {
        return ListQuotesResponse.newBuilder().addAllQuotes(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private com.sanigest.contract.billing.v1.QuoteStatus toStatus(Quote quote) {
        return toProto(com.sanigest.contract.billing.v1.QuoteStatus.class, STATUS, quote.statusOn(calendar.today()));
    }
}
