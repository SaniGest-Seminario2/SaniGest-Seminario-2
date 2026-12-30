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

import com.sanigest.billing.dtos.CashSessionDetail;
import com.sanigest.billing.dtos.CashSessionQuery;
import com.sanigest.billing.dtos.CloseSessionCommand;
import com.sanigest.billing.dtos.CollectionResult;
import com.sanigest.billing.dtos.ExtendSessionCommand;
import com.sanigest.billing.dtos.OpenSessionCommand;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RegisterCollectionCommand;
import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.enums.CashSessionStatus;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.policy.CashPolicy;
import com.sanigest.billing.service.CashSessionService;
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
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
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

    public OpenSessionCommand toCommand(OpenSessionRequest r) {
        company(r.getCompanyId());
        var errors = new ValidationErrors();
        var command = new OpenSessionCommand(r.getCompanyId(), decimal(r.getOpeningFloat(), "openingFloat", errors),
            r.getDurationHours(), uuid(r.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public ExtendSessionCommand toCommand(ExtendSessionRequest r) {
        company(r.getCompanyId());
        UUID sessionId = toSessionId(r.getSessionId());
        var errors = new ValidationErrors();
        var command = new ExtendSessionCommand(r.getCompanyId(), sessionId, r.getHours(), r.getVersion());
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public CloseSessionCommand toCommand(CloseSessionRequest r) {
        company(r.getCompanyId());
        UUID sessionId = toSessionId(r.getSessionId());
        var errors = new ValidationErrors();
        var command = new CloseSessionCommand(r.getCompanyId(), sessionId,
            decimal(r.getCountedCash(), "countedCash", errors), blankToNull(r.getNotes()), r.getVersion(),
            uuid(r.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    /** @throws ServiceException NOT_FOUND if the shift or the invoice are not UUIDs; INVALID_ARGUMENT with the errors */
    public RegisterCollectionCommand toCommand(RegisterCollectionRequest r) {
        company(r.getCompanyId());
        UUID sessionId = toSessionId(r.getSessionId());
        var errors = new ValidationErrors();
        UUID invoiceId = uuid(r.getInvoiceId(), "invoiceId", errors);
        if (invoiceId == null && !errors.hasErrors()) errors.reject("invoiceId", "Es obligatorio");
        var tenders = new java.util.ArrayList<RegisterCollectionCommand.Tender>();
        for (int i = 0; i < r.getTendersCount(); i++) {
            var t = r.getTenders(i);
            String field = "tenders[" + i + "].";
            tenders.add(new RegisterCollectionCommand.Tender(
                toDomain(PaymentMethod.class, t.getMethod(), METHOD, null, field + "method", errors),
                uuid(t.getAccountId(), field + "account", errors),
                decimal(t.getAmount(), field + "amount", errors), blankToNull(t.getReference())));
        }
        var command = new RegisterCollectionCommand(r.getCompanyId(), sessionId, invoiceId, r.getInvoiceVersion(),
            java.util.List.copyOf(tenders), blankToNull(r.getNotes()), r.getSessionVersion(),
            uuid(r.getIdempotencyKey(), "idempotencyKey", errors));
        CashPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    public CashSessionQuery toQuery(ListSessionsRequest r) {
        company(r.getCompanyId());
        var errors = new ValidationErrors();
        if (r.getPage() < 0 || r.getPage() > MAX_PAGE) errors.reject("page", "Debe estar entre 0 y " + MAX_PAGE);
        int size = r.getSize() == 0 ? DEFAULT_SIZE : r.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "Debe estar entre 1 y " + MAX_SIZE);
        LocalDate from = date(r.getFrom(), "from", errors);
        LocalDate to = date(r.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "Debe ser anterior o igual a to");
        var query = new CashSessionQuery(r.getCompanyId(), r.getPage(), size,
            toDomain(CashSessionStatus.class, r.getStatus(), STATUS, null, "status", errors), from, to,
            uuid(r.getCashierId(), "cashierId", errors));
        throwIfInvalid(errors);
        return query;
    }

    /** An id that is not a canonical UUID does not identify any shift: NOT_FOUND. */
    public UUID toSessionId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : uuid(value, "sessionId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, CashSessionService.NOT_FOUND);
        return id;
    }

    private static void company(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
    }

    public CashSessionResponse toResponse(CashSession s) {
        return CashSessionResponse.newBuilder().setSession(session(s)).build();
    }

    public CashSessionDetailResponse toResponse(CashSessionDetail d) {
        var builder = CashSessionDetailResponse.newBuilder().setSession(session(d.session()));
        d.collections().forEach(c -> builder.addCollections(collection(c)));
        d.sales().forEach(i -> builder.addSales(document(i.getId(), i.getNumber(), i.getCustomerName(), i.getTotal())));
        d.refunds().forEach(n -> builder.addRefunds(
            document(n.getInvoiceId(), n.getNumber(), n.getCustomerName(), n.getRefunded())));
        return builder.build();
    }

    public ListSessionsResponse toListResponse(PageResult<com.sanigest.contract.billing.v1.CashSession> page) {
        return ListSessionsResponse.newBuilder()
            .addAllSessions(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    public RegisterCollectionResponse toResponse(CollectionResult r) {
        return RegisterCollectionResponse.newBuilder()
            .setCollection(collection(r.collection()))
            .setBalance(money(r.invoice().getBalance()))
            .setPaymentStatus(paymentStatus(r.invoice()))
            .setInvoiceVersion(r.invoice().getVersion())
            .setTotals(totals(r.session()))
            .setSessionVersion(r.session().getVersion())
            .build();
    }

    public com.sanigest.contract.billing.v1.CashSession session(CashSession s) {
        var builder = com.sanigest.contract.billing.v1.CashSession.newBuilder()
            .setId(s.getId().toString())
            .setNumber(s.getNumber())
            .setCashierId(s.getCashierId().toString())
            .setOpenedBy(s.getCashierName())
            .setOpenedAt(timestamp(s.getOpenedAt()))
            .setOpeningFloat(money(s.getOpeningFloat()))
            .setStatus(proto(com.sanigest.contract.billing.v1.CashSessionStatus.class, STATUS, s.getStatus()))
            .setVersion(s.getVersion())
            .setTotals(totals(s))
            .setCountedCash(s.getCountedCash() == null ? "" : money(s.getCountedCash()))
            .setDifference(s.getDifference() == null ? "" : money(s.getDifference()))
            .setClosedBy(orEmpty(s.getClosedByName()))
            .setNotes(orEmpty(s.getNotes()))
            .setExpired(s.isExpired(clock.instant()));
        if (s.getExpiresAt() != null) builder.setExpiresAt(timestamp(s.getExpiresAt()));
        if (s.getClosedAt() != null) builder.setClosedAt(timestamp(s.getClosedAt()));
        return builder.build();
    }

    private static CashDocument document(UUID invoiceId, String number, String customerName, BigDecimal amount) {
        return CashDocument.newBuilder().setInvoiceId(invoiceId.toString()).setNumber(number)
            .setCustomerName(customerName).setAmount(money(amount)).build();
    }

    private static CashSessionTotals totals(CashSession s) {
        return CashSessionTotals.newBuilder()
            .setCollected(money(s.getCollected()))
            .setCash(money(s.getCashReceived()))
            .setCashChange(money(s.getCashChange()))
            .setNetCash(money(s.netCash()))
            .setOtherMethods(money(s.getOtherMethods()))
            .setExpectedCash(money(s.expectedCash()))
            .setCount(s.getCollectionsCount())
            .setCashSales(money(s.getCashSales()))
            .setCashRefunds(money(s.getCashRefunds()))
            .build();
    }

    private static com.sanigest.contract.billing.v1.CashCollection collection(CashCollection c) {
        var builder = com.sanigest.contract.billing.v1.CashCollection.newBuilder()
            .setId(c.getId().toString())
            .setNumber(c.getNumber())
            .setInvoiceId(c.getInvoiceId().toString())
            .setInvoiceNumber(c.getInvoiceNumber())
            .setCustomerName(c.getCustomerName())
            .setReceived(money(c.getReceived()))
            .setApplied(money(c.getApplied()))
            .setChange(money(c.getChange()))
            .setNotes(orEmpty(c.getNotes()));
        for (var t : c.getTenders()) {
            builder.addTenders(CashTender.newBuilder()
                .setMethod(proto(com.sanigest.contract.billing.v1.PaymentMethod.class, METHOD, t.getMethod()))
                .setAmount(money(t.getAmount()))
                .setReference(orEmpty(t.getReference()))
                .setPaymentId(t.getPaymentId() == null ? "" : t.getPaymentId().toString()));
        }
        if (c.getCreatedAt() != null) builder.setCreatedAt(timestamp(c.getCreatedAt()));
        return builder.build();
    }
}
