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

import com.sanigest.billing.dtos.command.CloseSessionCommand;
import com.sanigest.billing.dtos.command.ExtendSessionCommand;
import com.sanigest.billing.dtos.command.OpenSessionCommand;
import com.sanigest.billing.dtos.command.RegisterCollectionCommand;
import com.sanigest.billing.dtos.query.CashSessionQuery;
import com.sanigest.billing.dtos.result.CollectionResult;
import com.sanigest.billing.dtos.view.CashSessionDetail;
import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.enums.status.CashSessionStatus;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.CashSessionErrors;
import com.sanigest.billing.policy.CashPolicy;
import com.sanigest.contract.billing.v1.CashDocument;
import com.sanigest.contract.billing.v1.CashSessionDetailResponse;
import com.sanigest.contract.billing.v1.CashSessionResponse;
import com.sanigest.contract.billing.v1.CashSessionTotals;
import com.sanigest.contract.billing.v1.CashTender;
import com.sanigest.contract.billing.v1.CloseSessionRequest;
import com.sanigest.contract.billing.v1.ExtendSessionRequest;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.ListSessionsRequest;
import com.sanigest.contract.billing.v1.ListSessionsResponse;
import com.sanigest.contract.billing.v1.OpenSessionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Translates between the cash register gRPC contract and the domain, with the same form rules as
 * {@link InvoiceGrpcMapper} (canonical UUID, dates YYYY-MM-DD, decimals without sign or exponent, prefixed enums) and
 * then {@link CashPolicy}.
 * A single INVALID_ARGUMENT with all the errors ({@code campo: mensaje; ...}).
 */
@Component
public class CashGrpcMapper {

    private static final String STATUS = "CASH_SESSION_STATUS_";
    private static final String METHOD = "PAYMENT_METHOD_";
    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;

    private final Clock clock;

    public CashGrpcMapper(Clock clock) {
        this.clock = clock;
    }

    public OpenSessionCommand toCommand(OpenSessionRequest request) {
        requireCompany(request.getCompanyId());
        var errors = new ValidationErrors();
        var command = new OpenSessionCommand(request.getCompanyId(),
            parseDecimal(request.getOpeningFloat(), "openingFloat", errors),
            request.getDurationHours(), parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public ExtendSessionCommand toCommand(ExtendSessionRequest request) {
        requireCompany(request.getCompanyId());
        UUID sessionId = toSessionId(request.getSessionId());
        var errors = new ValidationErrors();
        var command = new ExtendSessionCommand(request.getCompanyId(), sessionId, request.getHours(),
            request.getVersion());
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public CloseSessionCommand toCommand(CloseSessionRequest request) {
        requireCompany(request.getCompanyId());
        UUID sessionId = toSessionId(request.getSessionId());
        var errors = new ValidationErrors();
        var command = new CloseSessionCommand(request.getCompanyId(), sessionId,
            parseDecimal(request.getCountedCash(), "countedCash", errors), blankToNull(request.getNotes()),
            request.getVersion(),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    /** @throws ServiceException NOT_FOUND if the shift or the invoice are not UUIDs; INVALID_ARGUMENT with the errors */
    public RegisterCollectionCommand toCommand(RegisterCollectionRequest request) {
        requireCompany(request.getCompanyId());
        UUID sessionId = toSessionId(request.getSessionId());
        var errors = new ValidationErrors();
        UUID invoiceId = parseUuid(request.getInvoiceId(), "invoiceId", errors);
        if (invoiceId == null && !errors.hasErrors()) errors.reject("invoiceId", "required");
        var tenders = new java.util.ArrayList<RegisterCollectionCommand.Tender>();
        for (int i = 0; i < request.getTendersCount(); i++) {
            var cashTender = request.getTenders(i);
            String field = "tenders[" + i + "].";
            tenders.add(new RegisterCollectionCommand.Tender(
                toDomain(PaymentMethod.class, cashTender.getMethod(), METHOD, null, field + "method", errors),
                parseUuid(cashTender.getAccountId(), field + "account", errors),
                parseDecimal(cashTender.getAmount(), field + "amount", errors),
                blankToNull(cashTender.getReference())));
        }
        var command = new RegisterCollectionCommand(request.getCompanyId(), sessionId, invoiceId,
            request.getInvoiceVersion(),
            java.util.List.copyOf(tenders), blankToNull(request.getNotes()), request.getSessionVersion(),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public CashSessionQuery toQuery(ListSessionsRequest request) {
        requireCompany(request.getCompanyId());
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > MAX_PAGE) errors.reject("page",
            "between(min=0|max=" + MAX_PAGE + ")");
        int size = request.getSize() == 0 ? DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "between(min=1|max=" + MAX_SIZE + ")");
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        var query = new CashSessionQuery(request.getCompanyId(), request.getPage(), size,
            toDomain(CashSessionStatus.class, request.getStatus(), STATUS, null, "status", errors), from, to,
            parseUuid(request.getCashierId(), "cashierId", errors));
        throwIfInvalid(errors);
        return query;
    }

    /** An id that is not a canonical UUID does not identify any shift: NOT_FOUND. */
    public UUID toSessionId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : parseUuid(value, "sessionId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, CashSessionErrors.NOT_FOUND);
        return id;
    }

    private static void requireCompany(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
    }

    public CashSessionResponse toResponse(CashSession cashSession) {
        return CashSessionResponse.newBuilder().setSession(toSession(cashSession)).build();
    }

    public CashSessionDetailResponse toResponse(CashSessionDetail cashSessionDetail) {
        var builder = CashSessionDetailResponse.newBuilder().setSession(toSession(cashSessionDetail.session()));
        cashSessionDetail.collections().forEach(cashCollection -> builder.addCollections(toCollection(cashCollection)));
        cashSessionDetail.sales().forEach(invoice ->
            builder.addSales(toDocument(invoice.getId(), invoice.getNumber(), invoice.getCustomerName(),
                invoice.getTotal())));
        cashSessionDetail.refunds().forEach(creditNote -> builder.addRefunds(
            toDocument(creditNote.getInvoiceId(), creditNote.getNumber(), creditNote.getCustomerName(),
                creditNote.getRefunded())));
        return builder.build();
    }

    public ListSessionsResponse toListResponse(PageResult<com.sanigest.contract.billing.v1.CashSession> page) {
        return ListSessionsResponse.newBuilder()
            .addAllSessions(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    public RegisterCollectionResponse toResponse(CollectionResult collectionResult) {
        return RegisterCollectionResponse.newBuilder()
            .setCollection(toCollection(collectionResult.collection()))
            .setBalance(formatMoney(collectionResult.invoice().getBalance()))
            .setPaymentStatus(paymentStatus(collectionResult.invoice()))
            .setInvoiceVersion(collectionResult.invoice().getVersion())
            .setTotals(toTotals(collectionResult.session()))
            .setSessionVersion(collectionResult.session().getVersion())
            .build();
    }

    public com.sanigest.contract.billing.v1.CashSession toSession(CashSession cashSession) {
        var builder = com.sanigest.contract.billing.v1.CashSession.newBuilder()
            .setId(cashSession.getId().toString())
            .setNumber(cashSession.getNumber())
            .setCashierId(cashSession.getCashierId().toString())
            .setOpenedBy(cashSession.getCashierName())
            .setOpenedAt(toTimestamp(cashSession.getOpenedAt()))
            .setOpeningFloat(formatMoney(cashSession.getOpeningFloat()))
            .setStatus(toProto(com.sanigest.contract.billing.v1.CashSessionStatus.class, STATUS,
                cashSession.getStatus()))
            .setVersion(cashSession.getVersion())
            .setTotals(toTotals(cashSession))
            .setCountedCash(cashSession.getCountedCash() == null ? "" : formatMoney(cashSession.getCountedCash()))
            .setDifference(cashSession.getDifference() == null ? "" : formatMoney(cashSession.getDifference()))
            .setClosedBy(orEmpty(cashSession.getClosedByName()))
            .setNotes(orEmpty(cashSession.getNotes()))
            .setExpired(cashSession.isExpired(clock.instant()));
        if (cashSession.getExpiresAt() != null) builder.setExpiresAt(toTimestamp(cashSession.getExpiresAt()));
        if (cashSession.getClosedAt() != null) builder.setClosedAt(toTimestamp(cashSession.getClosedAt()));
        return builder.build();
    }

    private static CashDocument toDocument(UUID invoiceId, String number, String customerName, BigDecimal amount) {
        return CashDocument.newBuilder().setInvoiceId(invoiceId.toString()).setNumber(number)
            .setCustomerName(customerName).setAmount(formatMoney(amount)).build();
    }

    private static CashSessionTotals toTotals(CashSession cashSession) {
        return CashSessionTotals.newBuilder()
            .setCollected(formatMoney(cashSession.getCollected()))
            .setCash(formatMoney(cashSession.getCashReceived()))
            .setCashChange(formatMoney(cashSession.getCashChange()))
            .setNetCash(formatMoney(cashSession.netCash()))
            .setOtherMethods(formatMoney(cashSession.getOtherMethods()))
            .setExpectedCash(formatMoney(cashSession.expectedCash()))
            .setCount(cashSession.getCollectionsCount())
            .setCashSales(formatMoney(cashSession.getCashSales()))
            .setCashRefunds(formatMoney(cashSession.getCashRefunds()))
            .build();
    }

    private static com.sanigest.contract.billing.v1.CashCollection toCollection(CashCollection cashCollection) {
        var builder = com.sanigest.contract.billing.v1.CashCollection.newBuilder()
            .setId(cashCollection.getId().toString())
            .setNumber(cashCollection.getNumber())
            .setInvoiceId(cashCollection.getInvoiceId().toString())
            .setInvoiceNumber(cashCollection.getInvoiceNumber())
            .setCustomerName(cashCollection.getCustomerName())
            .setReceived(formatMoney(cashCollection.getReceived()))
            .setApplied(formatMoney(cashCollection.getApplied()))
            .setChange(formatMoney(cashCollection.getChange()))
            .setNotes(orEmpty(cashCollection.getNotes()));
        for (var tender : cashCollection.getTenders()) {
            builder.addTenders(CashTender.newBuilder()
                .setMethod(toProto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD, tender.getMethod()))
                .setAmount(formatMoney(tender.getAmount()))
                .setReference(orEmpty(tender.getReference()))
                .setPaymentId(tender.getPaymentId() == null ? "" : tender.getPaymentId().toString()));
        }
        if (cashCollection.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(cashCollection.getCreatedAt()));
        return builder.build();
    }
}
