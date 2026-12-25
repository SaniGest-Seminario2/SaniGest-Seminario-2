package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.date;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.paymentStatus;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toDomain;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.uuid;

import com.sanigest.billing.dtos.SalePage;
import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.dtos.SaleTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.enums.SaleSort;
import com.sanigest.billing.service.SaleService;
import com.sanigest.contract.billing.v1.InvoicePageInfo;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleSummary;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Traduce entre el contrato gRPC de ventas y el dominio, con las mismas reglas de forma que {@link InvoiceGrpcMapper}
 * (UUID canónico, fechas AAAA-MM-DD, enums con prefijo). Un único INVALID_ARGUMENT con todos los errores.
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

    /** Un id que no es un UUID canónico no identifica a ninguna venta: NOT_FOUND. */
    public UUID toInvoiceId(String value) {
        var errors = new ValidationErrors();
        UUID id = value == null || value.isBlank() ? null : uuid(value, "invoiceId", errors);
        if (id == null || errors.hasErrors()) throw new ServiceException(ErrorCode.NOT_FOUND, SaleService.NOT_FOUND);
        return id;
    }

    public SaleSummary toSummary(Invoice i) {
        return SaleSummary.newBuilder()
            .setInvoiceId(i.getId().toString())
            .setNumber(i.getNumber())
            .setNcf(orEmpty(i.getNcf()))
            .setReceiptType(proto(InvoiceReceiptType.class, RECEIPT_TYPE, i.getReceiptType()))
            .setCustomerId(i.getCustomerId().toString())
            .setCustomerName(i.getCustomerName())
            .setIssueDate(i.getIssueDate().toString())
            .setPaymentCondition(proto(InvoicePaymentCondition.class, PAYMENT_CONDITION, i.getPaymentCondition()))
            .setTotal(money(i.getTotal()))
            .setCollected(money(i.getCollected()))
            .setCredited(money(i.getCredited()))
            .setBalance(money(i.getBalance()))
            .setPaymentStatus(paymentStatus(i))
            .build();
    }

    public SaleResponse toResponse(SaleSummary sale) {
        return SaleResponse.newBuilder().setSale(sale).build();
    }

    public ListSalesResponse toListResponse(SalePage<SaleSummary> result) {
        var page = result.page();
        SaleTotals t = result.totals();
        return ListSalesResponse.newBuilder()
            .addAllSales(page.items())
            .setPage(InvoicePageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .setSummary(com.sanigest.contract.billing.v1.SaleTotals.newBuilder()
                .setTotal(money(t.total()))
                .setCash(money(t.cash()))
                .setCredit(money(t.credit()))
                .setCount(t.count())
                .setAverageTicket(money(t.averageTicket()))
                .setOutstanding(money(t.outstanding())))
            .build();
    }
}
