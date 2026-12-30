package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.date;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.decimal;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.money;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.orEmpty;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.paymentStatus;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.proto;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.throwIfInvalid;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.timestamp;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toDomain;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.uuid;
import static com.sanigest.purchasing.utils.Texts.blankToNull;

import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableRequest;
import com.sanigest.contract.purchasing.v1.GetPayableRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesResponse;
import com.sanigest.contract.purchasing.v1.AgingAmounts;
import com.sanigest.contract.purchasing.v1.SupplierAgingRow;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesResponse;
import com.sanigest.contract.purchasing.v1.PageInfo;
import com.sanigest.contract.purchasing.v1.PayableResponse;
import com.sanigest.contract.purchasing.v1.PayableSummary;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentRequest;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentResponse;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.AgingBalances;
import com.sanigest.purchasing.dtos.ImportResult;
import com.sanigest.purchasing.dtos.OpeningPayable;
import com.sanigest.purchasing.dtos.PayableDetail;
import com.sanigest.purchasing.dtos.PayablePage;
import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.PayableTotals;
import com.sanigest.purchasing.dtos.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.SupplierAgingPage;
import com.sanigest.purchasing.dtos.SupplierPaymentResult;
import com.sanigest.purchasing.dtos.Withholdable;
import com.sanigest.purchasing.dtos.WithholdingRate;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.Withholding;
import com.sanigest.purchasing.enums.PayableAging;
import com.sanigest.purchasing.enums.PayableSort;
import com.sanigest.purchasing.enums.PayableStatusFilter;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;
import com.sanigest.purchasing.enums.WithholdingConcept;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.service.PayableService;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Translates between the accounts payable gRPC contract and the domain, with the same form rules as
 * {@link PurchaseGrpcMapper} (canonical UUID, YYYY-MM-DD dates, decimals without sign or exponent, enums with a prefix)
 * and then {@link SupplierPaymentPolicy}. A single INVALID_ARGUMENT with all the errors ({@code campo: mensaje; ...}).
 */
@Component
public class PayableGrpcMapper {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_TEXT = 100;

    private static final String STATUS_FILTER = "PAYABLE_STATUS_FILTER_";
    private static final String AGING = "PAYABLE_AGING_";
    private static final String SORT = "PAYABLE_SORT_";
    private static final String METHOD = "SUPPLIER_PAYMENT_METHOD_";
    private static final String TYPE = "PURCHASE_TYPE_";

    private final BusinessCalendar calendar;

    public PayableGrpcMapper(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    /** "Today" is fixed here, once per request: the same one for filtering, adding up and calculating {@code days_overdue}. */
    public PayableQuery toQuery(ListPayablesRequest request) {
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
        UUID supplierId = uuid(request.getSupplierId(), "supplierId", errors);
        var query = new PayableQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(PayableStatusFilter.class, request.getStatus(), STATUS_FILTER, null, "status", errors),
            toDomain(PayableAging.class, request.getAging(), AGING, null, "aging", errors),
            toDomain(PurchaseType.class, request.getType(), TYPE, null, "type", errors),
            supplierId, from, to, request.getIncludePaid(),
            toDomain(PayableSort.class, request.getSort(), SORT, PayableSort.DUE_DATE_ASC, "sort", errors),
            calendar.today(), null);
        throwIfInvalid(errors);
        return query;
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public RegisterSupplierPaymentCommand toCommand(RegisterSupplierPaymentRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        UUID purchaseId = toPurchaseId(request.getPurchaseId());
        var errors = new ValidationErrors();
        var command = new RegisterSupplierPaymentCommand(request.getCompanyId(), purchaseId,
            decimal(request.getAmount(), "amount", errors),
            date(request.getPaymentDate(), "paymentDate", errors),
            toDomain(SupplierPaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            uuid(request.getAccountId(), "account", errors),
            blankToNull(request.getReference()),
            blankToNull(request.getNotes()),
            request.getPurchaseVersion(),
            uuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            PurchaseGrpcMapper.withholding(request.getWithholding(), errors));
        SupplierPaymentPolicy.validate(command, errors);
        throwIfInvalid(errors);
        return command;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].campo: mensaje; ...} */
    public List<OpeningPayable> toOpeningPayables(ImportOpeningPayablesRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return ImportRows.map(request.getRowsList(), row -> {
            var errors = new ValidationErrors();
            var opening = new OpeningPayable(row.getSupplierTaxId(), row.getSupplierName(),
                toDomain(PurchaseType.class, row.getType(), TYPE, null, "type", errors), row.getNumber(),
                date(row.getDocumentDate(), "documentDate", errors), date(row.getDueDate(), "dueDate", errors),
                decimal(row.getBalance(), "balance", errors), decimal(row.getItbis(), "itbis", errors));
            throwIfInvalid(errors);
            return opening;
        });
    }

    public ImportOpeningPayablesResponse toResponse(ImportResult result) {
        return ImportOpeningPayablesResponse.newBuilder().setNewCount(result.newCount())
            .addAllExistingRows(result.existing()).build();
    }

    public UUID toPurchaseId(DeleteOpeningPayableRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return toPurchaseId(request.getPurchaseId());
    }

    public UUID toPurchaseId(GetPayableRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return toPurchaseId(request.getPurchaseId());
    }

    /** An id that is not a canonical UUID does not identify any receivable: NOT_FOUND. */
    UUID toPurchaseId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : uuid(value, "purchaseId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, PayableService.NOT_FOUND);
        return id;
    }

    /** Same page rules as the list; without other filters: the open receivables. */
    public PayableQuery toQuery(ListPayablesBySupplierRequest request) {
        return toQuery(ListPayablesRequest.newBuilder().setCompanyId(request.getCompanyId()).setPage(request.getPage())
            .setSize(request.getSize()).build());
    }

    public ListPayablesBySupplierResponse toResponse(SupplierAgingPage result) {
        var page = result.page();
        var response = ListPayablesBySupplierResponse.newBuilder()
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(amounts(result.totals()))
            .setAsOf(result.asOf().toString());
        page.items().forEach(row -> response.addSuppliers(SupplierAgingRow.newBuilder()
            .setSupplierId(row.supplierId().toString()).setSupplierName(row.supplierName())
            .setAmounts(amounts(row.balances()))));
        return response.build();
    }

    private static AgingAmounts amounts(AgingBalances b) {
        return AgingAmounts.newBuilder().setOutstanding(money(b.outstanding())).setOverdue(money(b.overdue()))
            .setCurrent(money(b.current())).setD130(money(b.d1To30())).setD3160(money(b.d31To60()))
            .setD6190(money(b.d61To90())).setD90Plus(money(b.d90Plus())).build();
    }

    public PayableSummary toSummary(Purchase p, LocalDate today) {
        return PayableSummary.newBuilder()
            .setPurchaseId(p.getId().toString())
            .setPurchaseNumber(p.getNumber())
            .setType(proto(com.sanigest.contract.purchasing.v1.PurchaseType.class, TYPE, p.getType()))
            .setConcept(p.getConcept())
            .setLineCount(p.getLineCount())
            .setSupplierId(p.getSupplierId().toString())
            .setSupplierName(p.getSupplierName())
            .setSupplierInvoiceNumber(orEmpty(p.getSupplierInvoiceNumber()))
            .setNcf(orEmpty(p.getNcf()))
            .setDocumentDate(p.getDocumentDate().toString())
            .setDueDate(p.getDueDate().toString())
            .setTotal(money(p.getTotal()))
            .setCredited(money(p.getCredited()))
            .setDebited(money(p.getDebited()))
            .setIsrWithheld(money(p.getIsrWithheld()))
            .setItbisWithheld(money(p.getItbisWithheld()))
            .setPaid(money(p.getNetTotal().subtract(p.getBalance())))
            .setBalance(money(p.getBalance()))
            .setPaymentStatus(paymentStatus(p))
            .setOpeningBalance(p.isOpeningBalance())
            .setDaysOverdue(p.getBalance().signum() > 0 ? BusinessCalendar.daysOverdue(p.getDueDate(), today) : 0)
            .build();
    }

    public ListPayablesResponse toListResponse(PayablePage<PayableSummary> result) {
        var page = result.page();
        PayableTotals t = result.totals();
        return ListPayablesResponse.newBuilder()
            .addAllPayables(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.purchasing.v1.PayableTotals.newBuilder()
                .setOutstanding(money(t.outstanding()))
                .setOverdue(money(t.overdue()))
                .setCurrent(money(t.current()))
                .setD130(money(t.d1To30()))
                .setD3160(money(t.d31To60()))
                .setD6190(money(t.d61To90()))
                .setD90Plus(money(t.d90Plus()))
                .setPaidInRange(money(t.paidInRange())))
            .build();
    }

    public PayableResponse toResponse(PayableDetail detail) {
        var builder = PayableResponse.newBuilder()
            .setPayable(toSummary(detail.purchase(), detail.today()))
            .setPurchaseVersion(detail.purchase().getVersion())
            .setWithholdable(withholdable(detail.withholdable()));
        detail.payments().forEach(p -> builder.addPayments(payment(p)));
        return builder.build();
    }

    public RegisterSupplierPaymentResponse toResponse(SupplierPaymentResult result) {
        var purchase = result.purchase();
        return RegisterSupplierPaymentResponse.newBuilder()
            .setPayment(payment(result.payment()))
            .setBalance(money(purchase.getBalance()))
            .setPaymentStatus(paymentStatus(purchase))
            .setPurchaseVersion(purchase.getVersion())
            .setIsrWithheld(money(purchase.getIsrWithheld()))
            .setItbisWithheld(money(purchase.getItbisWithheld()))
            .setWithholdable(withholdable(result.withholdable()))
            .build();
    }

    private static com.sanigest.contract.purchasing.v1.SupplierPayment payment(SupplierPayment p) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierPayment.newBuilder()
            .setId(p.getId().toString())
            .setNumber(p.getNumber())
            .setAmount(money(p.getAmount()))
            .setPaidOut(money(p.getPaidOut()))
            .setPaymentDate(p.getPaymentDate().toString())
            .setMethod(proto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD, p.getMethod()))
            .setReference(orEmpty(p.getReference()))
            .setNotes(orEmpty(p.getNotes()))
            .setCreatedBy(p.getCreatedByName());
        if (p.getCreatedAt() != null) builder.setCreatedAt(timestamp(p.getCreatedAt()));
        if (p.getWithholding().getTotal().signum() > 0) builder.setWithholding(withholding(p.getWithholding()));
        return builder.build();
    }

    private static com.sanigest.contract.purchasing.v1.Withholding withholding(Withholding w) {
        var builder = com.sanigest.contract.purchasing.v1.Withholding.newBuilder()
            .setIsrBase(money(w.getIsrBase())).setIsrAmount(money(w.getIsrAmount()))
            .setItbisBase(money(w.getItbisBase())).setItbisAmount(money(w.getItbisAmount()));
        if (w.getIsrConcept() != null) builder.setIsrConcept(concept(w.getIsrConcept())).setIsrRate(money(w.getIsrRate()));
        if (w.getItbisConcept() != null) {
            builder.setItbisConcept(concept(w.getItbisConcept())).setItbisRate(money(w.getItbisRate()));
        }
        return builder.build();
    }

    private static com.sanigest.contract.purchasing.v1.Withholdable withholdable(Withholdable w) {
        var builder = com.sanigest.contract.purchasing.v1.Withholdable.newBuilder()
            .setIsrBase(money(w.isrBase())).setItbisBase(money(w.itbisBase()))
            .setSupplierTaxId(orEmpty(w.supplierTaxId()));
        if (w.isrConcept() != null) builder.setIsrConcept(concept(w.isrConcept()));
        return builder.build();
    }

    public ListWithholdingRatesResponse toRatesResponse(List<WithholdingRate> rates) {
        var response = ListWithholdingRatesResponse.newBuilder();
        rates.forEach(r -> response.addRates(com.sanigest.contract.purchasing.v1.WithholdingRate.newBuilder()
            .setConcept(concept(r.concept())).setValidFrom(r.validFrom().toString()).setRate(money(r.rate()))));
        return response.build();
    }

    private static com.sanigest.contract.purchasing.v1.WithholdingConcept concept(WithholdingConcept value) {
        return proto(com.sanigest.contract.purchasing.v1.WithholdingConcept.class, PurchaseGrpcMapper.CONCEPT, value);
    }
}
