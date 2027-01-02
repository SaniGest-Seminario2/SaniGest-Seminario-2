package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDate;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.paymentStatus;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseUuid;

import com.sanigest.billing.dtos.page.SalePage;
import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.dtos.summary.SaleTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.sort.SaleSort;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.exceptions.SaleErrors;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleSummary;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Translates between the sales gRPC contract and the domain, with the same form rules as {@link InvoiceGrpcMapper}
 * (canonical UUID, dates YYYY-MM-DD, prefixed enums). A single INVALID_ARGUMENT with all the errors.
 */
@Component
public class SaleGrpcMapper {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;
    static final int MAX_TEXT = 100;
    private static final String SORT = "SALE_SORT_";
    private static final String PAYMENT_CONDITION = "INVOICE_PAYMENT_CONDITION_";
    private static final String RECEIPT_TYPE = "INVOICE_RECEIPT_TYPE_";

    public SaleQuery toQuery(ListSalesRequest request) {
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
        UUID customerId = parseUuid(request.getCustomerId(), "customerId", errors);
        var query = new SaleQuery(request.getCompanyId(), request.getPage(), size, text, from, to,
            toDomain(PaymentCondition.class, request.getPaymentCondition(), PAYMENT_CONDITION, null,
                "paymentCondition", errors),
            toDomain(PaymentStatus.class, request.getPaymentStatus(), InvoiceGrpcMapper.PAYMENT_STATUS, null,
                "paymentStatus", errors),
            customerId,
            toDomain(SaleSort.class, request.getSort(), SORT, SaleSort.ISSUE_DATE_DESC, "sort", errors));
        throwIfInvalid(errors);
        return query;
    }

    /** An id that is not a canonical UUID does not identify any sale: NOT_FOUND. */
    public UUID toInvoiceId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : parseUuid(value, "invoiceId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, SaleErrors.NOT_FOUND);
        return id;
    }

    public SaleSummary toSummary(Invoice invoice) {
        return SaleSummary.newBuilder()
            .setInvoiceId(invoice.getId().toString())
            .setNumber(invoice.getNumber())
            .setNcf(orEmpty(invoice.getNcf()))
            .setReceiptType(toProto(InvoiceReceiptType.class, RECEIPT_TYPE, invoice.getReceiptType()))
            .setCustomerId(invoice.getCustomerId().toString())
            .setCustomerName(invoice.getCustomerName())
            .setIssueDate(invoice.getIssueDate().toString())
            .setPaymentCondition(toProto(InvoicePaymentCondition.class, PAYMENT_CONDITION,
                invoice.getPaymentCondition()))
            .setTotal(formatMoney(invoice.getTotal()))
            .setCollected(formatMoney(invoice.getCollected()))
            .setCredited(formatMoney(invoice.getCredited()))
            .setBalance(formatMoney(invoice.getBalance()))
            .setPaymentStatus(paymentStatus(invoice))
            .build();
    }

    public SaleResponse toResponse(SaleSummary sale) {
        return SaleResponse.newBuilder().setSale(sale).build();
    }

    public ListSalesResponse toListResponse(SalePage<SaleSummary> result) {
        var page = result.page();
        SaleTotals saleTotals = result.totals();
        return ListSalesResponse.newBuilder()
            .addAllSales(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.billing.v1.SaleTotals.newBuilder()
                .setTotal(formatMoney(saleTotals.total()))
                .setCash(formatMoney(saleTotals.cash()))
                .setCredit(formatMoney(saleTotals.credit()))
                .setCount(saleTotals.count())
                .setAverageTicket(formatMoney(saleTotals.averageTicket()))
                .setOutstanding(formatMoney(saleTotals.outstanding())))
            .build();
    }
}
