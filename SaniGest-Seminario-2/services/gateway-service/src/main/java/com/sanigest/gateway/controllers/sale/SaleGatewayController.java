package com.sanigest.gateway.controllers.sale;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.GetSaleRequest;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.SaleSort;
import com.sanigest.gateway.dtos.sale.SaleBody;
import com.sanigest.gateway.dtos.sale.SalePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.sale.SaleRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.SaleServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * A company's sales: query of the issued invoices, collected or not. It neither authenticates nor authorizes: it
 * forwards the {@code Authorization} header to Billing Service, which validates the JWT and requires
 * {@code SALES_READ}. Only the form is validated here (integers, enums, UUIDs, search length); the service validates
 * dates and ranges. See docs/sale-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class SaleGatewayController {

    static final String LISTED_MESSAGE = "Sales retrieved";
    static final String READ_MESSAGE = "Sale retrieved";
    static final int MAX_QUERY_LENGTH = 100;

    private final SaleServiceClient client;

    public SaleGatewayController(SaleServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list with a {@code summary} over the whole filter. Filters: {@code search}, {@code from}/{@code to}
     * (YYYY-MM-DD on the issue date), {@code paymentCondition} (CASH, CREDIT), {@code paymentStatus} (PAID, PENDING,
     * PARTIAL), {@code customerId} and {@code sort} ({@code -issueDate} by default, {@code issueDate} or
     * {@code -total}).
     * Read without effects: safe to retry.
     */
    @GetMapping("/sales")
    @ResponseBodyType(SalePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "paymentCondition", required = false) String paymentCondition,
            @RequestParam(value = "paymentStatus", required = false) String paymentStatus,
            @RequestParam(value = "customerId", required = false) String customerId,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListSalesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setPaymentCondition(validator.enumParam("paymentCondition", paymentCondition,
                SaleRestMapper::parseCondition,
                InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED, SaleRestMapper.CONDITIONS))
            .setPaymentStatus(validator.enumParam("paymentStatus", paymentStatus, SaleRestMapper::parsePaymentStatus,
                InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED, SaleRestMapper.PAYMENT_STATUSES))
            .setCustomerId(customerId == null || customerId.isBlank() ? ""
                : validator.requireUuid("customerId", customerId.strip()))
            .setSort(validator.enumParam("sort", sort, SaleRestMapper::parseSort, SaleSort.SALE_SORT_UNSPECIFIED,
                SaleRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListSales", observer -> client.listSales(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, SaleRestMapper::toSales);
    }

    /** One sale. 404 if it does not exist, is a draft, belongs to another company or the id is not a UUID. Safe to retry. */
    @GetMapping("/sales/{invoiceId}")
    @ResponseBodyType(SaleBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetSaleRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setInvoiceId(invoiceId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetSale", observer -> client.getSale(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, SaleRestMapper::toDetail);
    }
}
