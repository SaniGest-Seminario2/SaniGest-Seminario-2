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

import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.QuoteCommand;
import com.sanigest.billing.dtos.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.QuoteStatus;
import com.sanigest.billing.policy.QuotePolicy;
import com.sanigest.billing.service.QuoteService;
import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteInput;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteSummary;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Traduce entre el contrato gRPC de cotizaciones y el dominio, con las reglas de forma de {@link InvoiceGrpcMapper}. */
@Component
public class QuoteGrpcMapper {

    private static final String STATUS = "QUOTE_STATUS_";

    private final BusinessCalendar calendar;

    public QuoteGrpcMapper(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public QuoteCommand toCommand(QuoteInput input) {
        if (input.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        var values = new QuoteCommand(input.getCompanyId(), uuid(input.getCustomerId(), "customerId", errors),
            date(input.getValidUntil(), "validUntil", errors), blankToNull(input.getNotes()),
            InvoiceGrpcMapper.lines(input.getLinesList(), errors));
        QuotePolicy.validate(values, errors);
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

    /** Un id que no es un UUID no identifica a ninguna cotización: NOT_FOUND. */
    public UUID toQuoteId(String value) {
        UUID id = canonicalUuid(value);
        if (id == null) throw new ServiceException(ErrorCode.NOT_FOUND, QuoteService.NOT_FOUND);
        return id;
    }

    /** Solo se admiten {@code REJECTED} y {@code OPEN}: los demás estados no los elige el usuario. */
    public boolean toRejected(ChangeQuoteStatusRequest request) {
        return switch (request.getStatus()) {
            case QUOTE_STATUS_REJECTED -> true;
            case QUOTE_STATUS_OPEN -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "status: Debe ser OPEN o REJECTED");
        };
    }

    public QuoteQuery toQuery(ListQuotesRequest request) {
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
        var status = toDomain(QuoteStatus.class, request.getStatus(), STATUS, null, "status", errors);
        throwIfInvalid(errors);
        return new QuoteQuery(request.getCompanyId(), request.getPage(), size, text, status, calendar.today());
    }

    public QuoteResponse toResponse(Quote q) {
        return QuoteResponse.newBuilder()
            .setId(q.getId().toString()).setCompanyId(q.getCompanyId()).setNumber(q.getNumber()).setStatus(status(q))
            .setCustomerId(q.getCustomerId().toString()).setCustomerName(q.getCustomerName())
            .setCustomerTaxId(orEmpty(q.getCustomerTaxId()))
            .setIssueDate(q.getIssueDate().toString()).setValidUntil(q.getValidUntil().toString())
            .setNotes(orEmpty(q.getNotes()))
            .addAllLines(q.getLines().stream().map(InvoiceGrpcMapper::line).toList())
            .setSubtotal(money(q.getSubtotal())).setDiscount(money(q.getDiscount())).setItbis(money(q.getItbis()))
            .setTotal(money(q.getTotal()))
            .setInvoiceId(q.getInvoiceId() == null ? "" : q.getInvoiceId().toString())
            .setInvoiceNumber(orEmpty(q.getInvoiceNumber()))
            .setVersion(q.getVersion()).setCreatedAt(timestamp(q.getCreatedAt())).setUpdatedAt(timestamp(q.getUpdatedAt()))
            .build();
    }

    public QuoteSummary toSummary(Quote q) {
        return QuoteSummary.newBuilder().setId(q.getId().toString()).setNumber(q.getNumber()).setStatus(status(q))
            .setCustomerName(q.getCustomerName()).setIssueDate(q.getIssueDate().toString())
            .setValidUntil(q.getValidUntil().toString()).setTotal(money(q.getTotal())).build();
    }

    public ListQuotesResponse toListResponse(PageResult<QuoteSummary> page) {
        return ListQuotesResponse.newBuilder().addAllQuotes(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private com.sanigest.contract.billing.v1.QuoteStatus status(Quote q) {
        return proto(com.sanigest.contract.billing.v1.QuoteStatus.class, STATUS, q.statusOn(calendar.today()));
    }
}
