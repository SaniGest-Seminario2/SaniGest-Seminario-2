package com.sanigest.purchasing.mappers;

import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.parseDate;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.parseDecimal;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.formatMoney;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.orEmpty;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.paymentStatus;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toProto;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.throwIfInvalid;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toTimestamp;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.toDomain;
import static com.sanigest.purchasing.mappers.PurchaseGrpcMapper.parseUuid;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.contract.purchasing.v1.AgingAmounts;
import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableRequest;
import com.sanigest.contract.purchasing.v1.GetPayableRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesResponse;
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
import com.sanigest.contract.purchasing.v1.SupplierAgingRow;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.page.PayablePage;
import com.sanigest.purchasing.dtos.page.SupplierAgingPage;
import com.sanigest.purchasing.dtos.query.PayableQuery;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.dtos.result.SupplierPaymentResult;
import com.sanigest.purchasing.dtos.summary.AgingBalances;
import com.sanigest.purchasing.dtos.summary.PayableTotals;
import com.sanigest.purchasing.dtos.view.PayableDetail;
import com.sanigest.purchasing.dtos.view.Withholdable;
import com.sanigest.purchasing.dtos.view.WithholdingRate;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.filter.PayableAging;
import com.sanigest.purchasing.enums.filter.PayableStatusFilter;
import com.sanigest.purchasing.enums.sort.PayableSort;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.utils.time.BusinessCalendar;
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
            errors.reject("page", "between(min=0|max=" + MAX_PAGE + ")");
        }
        int size = request.getSize() == 0 ? DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > MAX_SIZE) errors.reject("size", "between(min=1|max=" + MAX_SIZE + ")");
        String text = request.getQuery().strip();
        if (text.length() > MAX_TEXT) errors.reject("query", "maxCharacters(max=" + MAX_TEXT + ")");
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        UUID supplierId = parseUuid(request.getSupplierId(), "supplierId", errors);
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
            parseDecimal(request.getAmount(), "amount", errors),
            parseDate(request.getPaymentDate(), "paymentDate", errors),
            toDomain(SupplierPaymentMethod.class, request.getMethod(), METHOD, null, "method", errors),
            parseUuid(request.getAccountId(), "account", errors),
            blankToNull(request.getReference()),
            blankToNull(request.getNotes()),
            request.getPurchaseVersion(),
            parseUuid(request.getIdempotencyKey(), "idempotencyKey", errors),
            PurchaseGrpcMapper.toWithholding(request.getWithholding(), errors));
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
                parseDate(row.getDocumentDate(), "documentDate", errors),
                parseDate(row.getDueDate(), "dueDate", errors),
                parseDecimal(row.getBalance(), "balance", errors), parseDecimal(row.getItbis(), "itbis", errors));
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
        UUID id = value == null || value.isBlank() ? null : parseUuid(value, "purchaseId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, PayableErrors.NOT_FOUND);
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
            .setSummary(toAmounts(result.totals()))
            .setAsOf(result.asOf().toString());
        page.items().forEach(row -> response.addSuppliers(SupplierAgingRow.newBuilder()
            .setSupplierId(row.supplierId().toString()).setSupplierName(row.supplierName())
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

    public PayableSummary toSummary(Purchase purchase, LocalDate today) {
        return PayableSummary.newBuilder()
            .setPurchaseId(purchase.getId().toString())
            .setPurchaseNumber(purchase.getNumber())
            .setType(toProto(com.sanigest.contract.purchasing.v1.PurchaseType.class, TYPE, purchase.getType()))
            .setConcept(purchase.getConcept())
            .setLineCount(purchase.getLineCount())
            .setSupplierId(purchase.getSupplierId().toString())
            .setSupplierName(purchase.getSupplierName())
            .setSupplierInvoiceNumber(orEmpty(purchase.getSupplierInvoiceNumber()))
            .setNcf(orEmpty(purchase.getNcf()))
            .setDocumentDate(purchase.getDocumentDate().toString())
            .setDueDate(purchase.getDueDate().toString())
            .setTotal(formatMoney(purchase.getTotal()))
            .setCredited(formatMoney(purchase.getCredited()))
            .setDebited(formatMoney(purchase.getDebited()))
            .setIsrWithheld(formatMoney(purchase.getIsrWithheld()))
            .setItbisWithheld(formatMoney(purchase.getItbisWithheld()))
            .setPaid(formatMoney(purchase.getNetTotal().subtract(purchase.getBalance())))
            .setBalance(formatMoney(purchase.getBalance()))
            .setPaymentStatus(paymentStatus(purchase))
            .setOpeningBalance(purchase.isOpeningBalance())
            .setDaysOverdue(purchase.getBalance()
                .signum() > 0 ? BusinessCalendar.daysOverdue(purchase.getDueDate(), today) : 0)
            .build();
    }

    public ListPayablesResponse toListResponse(PayablePage<PayableSummary> result) {
        var page = result.page();
        PayableTotals payableTotals = result.totals();
        return ListPayablesResponse.newBuilder()
            .addAllPayables(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.purchasing.v1.PayableTotals.newBuilder()
                .setOutstanding(formatMoney(payableTotals.outstanding()))
                .setOverdue(formatMoney(payableTotals.overdue()))
                .setCurrent(formatMoney(payableTotals.current()))
                .setD130(formatMoney(payableTotals.d1To30()))
                .setD3160(formatMoney(payableTotals.d31To60()))
                .setD6190(formatMoney(payableTotals.d61To90()))
                .setD90Plus(formatMoney(payableTotals.d90Plus()))
                .setPaidInRange(formatMoney(payableTotals.paidInRange())))
            .build();
    }

    public PayableResponse toResponse(PayableDetail detail) {
        var builder = PayableResponse.newBuilder()
            .setPayable(toSummary(detail.purchase(), detail.today()))
            .setPurchaseVersion(detail.purchase().getVersion())
            .setWithholdable(toWithholdable(detail.withholdable()));
        detail.payments().forEach(supplierPayment -> builder.addPayments(toPayment(supplierPayment)));
        return builder.build();
    }

    public RegisterSupplierPaymentResponse toResponse(SupplierPaymentResult result) {
        var purchase = result.purchase();
        return RegisterSupplierPaymentResponse.newBuilder()
            .setPayment(toPayment(result.payment()))
            .setBalance(formatMoney(purchase.getBalance()))
            .setPaymentStatus(paymentStatus(purchase))
            .setPurchaseVersion(purchase.getVersion())
            .setIsrWithheld(formatMoney(purchase.getIsrWithheld()))
            .setItbisWithheld(formatMoney(purchase.getItbisWithheld()))
            .setWithholdable(toWithholdable(result.withholdable()))
            .build();
    }

    private static com.sanigest.contract.purchasing.v1.SupplierPayment toPayment(SupplierPayment supplierPayment) {
        var builder = com.sanigest.contract.purchasing.v1.SupplierPayment.newBuilder()
            .setId(supplierPayment.getId().toString())
            .setNumber(supplierPayment.getNumber())
            .setAmount(formatMoney(supplierPayment.getAmount()))
            .setPaidOut(formatMoney(supplierPayment.getPaidOut()))
            .setPaymentDate(supplierPayment.getPaymentDate().toString())
            .setMethod(toProto(com.sanigest.contract.purchasing.v1.SupplierPaymentMethod.class, METHOD,
                supplierPayment.getMethod()))
            .setReference(orEmpty(supplierPayment.getReference()))
            .setNotes(orEmpty(supplierPayment.getNotes()))
            .setCreatedBy(supplierPayment.getCreatedByName());
        if (supplierPayment.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(supplierPayment.getCreatedAt()));
        if (supplierPayment.getWithholding().getTotal()
            .signum() > 0) builder.setWithholding(toWithholding(supplierPayment.getWithholding()));
        return builder.build();
    }

    private static com.sanigest.contract.purchasing.v1.Withholding toWithholding(Withholding withholding) {
        var builder = com.sanigest.contract.purchasing.v1.Withholding.newBuilder()
            .setIsrBase(formatMoney(withholding.getIsrBase())).setIsrAmount(formatMoney(withholding.getIsrAmount()))
            .setItbisBase(formatMoney(withholding.getItbisBase()))
            .setItbisAmount(formatMoney(withholding.getItbisAmount()));
        if (withholding.getIsrConcept() != null) builder.setIsrConcept(toConcept(withholding.getIsrConcept()))
            .setIsrRate(formatMoney(withholding.getIsrRate()));
        if (withholding.getItbisConcept() != null) {
            builder.setItbisConcept(toConcept(withholding.getItbisConcept()))
                .setItbisRate(formatMoney(withholding.getItbisRate()));
        }
        return builder.build();
    }

    private static com.sanigest.contract.purchasing.v1.Withholdable toWithholdable(Withholdable withholdable) {
        var builder = com.sanigest.contract.purchasing.v1.Withholdable.newBuilder()
            .setIsrBase(formatMoney(withholdable.isrBase())).setItbisBase(formatMoney(withholdable.itbisBase()))
            .setSupplierTaxId(orEmpty(withholdable.supplierTaxId()));
        if (withholdable.isrConcept() != null) builder.setIsrConcept(toConcept(withholdable.isrConcept()));
        return builder.build();
    }

    public ListWithholdingRatesResponse toRatesResponse(List<WithholdingRate> rates) {
        var response = ListWithholdingRatesResponse.newBuilder();
        rates.forEach(withholdingRate ->
            response.addRates(com.sanigest.contract.purchasing.v1.WithholdingRate.newBuilder()
            .setConcept(toConcept(withholdingRate.concept())).setValidFrom(withholdingRate.validFrom().toString())
            .setRate(formatMoney(withholdingRate.rate()))));
        return response.build();
    }

    private static com.sanigest.contract.purchasing.v1.WithholdingConcept toConcept(WithholdingConcept value) {
        return toProto(com.sanigest.contract.purchasing.v1.WithholdingConcept.class, PurchaseGrpcMapper.CONCEPT, value);
    }
}
