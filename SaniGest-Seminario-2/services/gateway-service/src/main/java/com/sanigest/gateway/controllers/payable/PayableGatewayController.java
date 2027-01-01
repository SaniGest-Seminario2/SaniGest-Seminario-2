package com.sanigest.gateway.controllers.payable;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableRequest;
import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableResponse;
import com.sanigest.contract.purchasing.v1.GetPayableRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesRequest;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesRequest;
import com.sanigest.contract.purchasing.v1.OpeningPayable;
import com.sanigest.contract.purchasing.v1.PayableAging;
import com.sanigest.contract.purchasing.v1.PayableSort;
import com.sanigest.contract.purchasing.v1.PayableStatusFilter;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentRequest;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.controllers.receivable.ReceivableGatewayController;
import com.sanigest.gateway.dtos.common.AgingPageBody;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.payable.PayableBody;
import com.sanigest.gateway.dtos.payable.PayablePageBody;
import com.sanigest.gateway.dtos.payable.RegisteredSupplierPaymentBody;
import com.sanigest.gateway.dtos.payable.SupplierAgingBody;
import com.sanigest.gateway.dtos.purchase.WithholdingRateBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.payable.PayableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.purchasing.PayableServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * A company's accounts payable and supplier payments. It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Purchasing Service, which validates the JWT and requires {@code PAYABLES_READ} (list
 * and record) or {@code PAYABLES_MANAGE} (recording a payment), plus the read permission of the type
 * ({@code PURCHASES_READ} or {@code EXPENSES_READ}). Only the form is validated here: JSON types, required fields,
 * enum values and allowed properties. The service validates amounts, dates, balance and version. Mirror of
 * {@link ReceivableGatewayController}; see docs/payable-api.md.
 * <p>
 * The payment requires {@code Idempotency-Key} (UUID): after a 504 the client can repeat it with the same key and gets
 * the already recorded payment, without duplicating it.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class PayableGatewayController {

    static final String LISTED_MESSAGE = "Payables retrieved";
    static final String AGING_MESSAGE = "Aging retrieved";
    static final String READ_MESSAGE = "Payable retrieved";
    static final String REGISTERED_MESSAGE = "Payment recorded";
    static final String CHECKED_MESSAGE = "File checked";
    static final String IMPORTED_MESSAGE = "Import completed";
    static final String DELETED_MESSAGE = "Opening balance deleted";
    static final Set<String> OPENING_PROPERTIES = Set.of("supplierTaxId", "supplierName", "type", "number", "documentDate", "dueDate", "balance",
        "itbis");
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String RATES_MESSAGE = "Withholding rates retrieved";
    static final Set<String> PAYMENT_PROPERTIES = Set.of("amount", "paymentDate", "method", "account", "reference", "notes",
        "purchaseVersion", "withholding");

    private final PayableServiceClient client;

    public PayableGatewayController(PayableServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list with {@code summary}. Filters: {@code search}, {@code status} (PENDING, PARTIAL, PAID, OVERDUE),
     * {@code aging} (CURRENT, D1_30, D31_60, D61_90, D90_PLUS), {@code type} (PURCHASE, EXPENSE, ASSET),
     * {@code supplierId}, {@code from}/{@code to} (YYYY-MM-DD on the due date), {@code includePaid} and {@code sort}
     * ({@code dueDate} by default, {@code -dueDate} or {@code -balance}). Without {@code status}, paid ones are
     * excluded unless {@code includePaid=true}. Read without effects: safe to retry.
     */
    @GetMapping("/payables")
    @ResponseBodyType(PayablePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "aging", required = false) String aging,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "supplierId", required = false) String supplierId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "includePaid", required = false) String includePaid,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestValidator.MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + RequestValidator.MAX_QUERY_LENGTH + ")");
        }
        var request = ListPayablesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, PayableRestMapper::parseStatus,
                PayableStatusFilter.PAYABLE_STATUS_FILTER_UNSPECIFIED, PayableRestMapper.STATUSES))
            .setAging(validator.enumParam("aging", aging, PayableRestMapper::parseAging,
                PayableAging.PAYABLE_AGING_UNSPECIFIED, PayableRestMapper.AGINGS))
            .setType(validator.enumParam("type", type, PayableRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PayableRestMapper.TYPES))
            .setSupplierId(supplierId == null || supplierId.isBlank() ? ""
                : validator.requireUuid("supplierId", supplierId.strip()))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setIncludePaid(validator.enumParam("includePaid", includePaid, PayableRestMapper::parseBoolean,
                Boolean.FALSE, PayableRestMapper.BOOLEANS))
            .setSort(validator.enumParam("sort", sort, PayableRestMapper::parseSort,
                PayableSort.PAYABLE_SORT_UNSPECIFIED, PayableRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPayables", observer -> client.listPayables(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, PayableRestMapper::toPayables);
    }

    /**
     * Aging of balances: one row per supplier with a balance, from highest to lowest, and the total in
     * {@code summary}; it requires {@code PAYABLES_READ}. Safe to retry.
     */
    @GetMapping("/payables/by-supplier")
    @ResponseBodyType(value = SupplierAgingBody.class, in = AgingPageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> bySupplier(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListPayablesBySupplierRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPayablesBySupplier",
            observer -> client.listPayablesBySupplier(request, authorization, observer),
            HttpStatus.OK, AGING_MESSAGE, PayableRestMapper::bySupplier);
    }

    /**
     * Record with {@code purchaseVersion} and the payment history. 404 if the record does not exist, is a draft, is
     * cash or the id is not a UUID; 403 if the user cannot read its type. Safe to retry.
     */
    @GetMapping("/payables/{purchaseId}")
    @ResponseBodyType(PayableBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetPayableRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetPayable", observer -> client.getPayable(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, PayableRestMapper::toDetail);
    }

    /**
     * Withholding rates with the date from which each one applies, earlier ones included; it requires
     * {@code PAYABLES_READ}.
     * Safe to retry.
     */
    @GetMapping("/withholding-rates")
    @ResponseBodyType(value = WithholdingRateBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> withholdingRates(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListWithholdingRatesRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListWithholdingRates", observer -> client.listWithholdingRates(request, authorization, observer),
            HttpStatus.OK, RATES_MESSAGE, PayableRestMapper::withholdingRates);
    }

    /**
     * Records a supplier payment; it requires {@code PAYABLES_MANAGE}. It answers 201 with the payment and the new balance,
     * also when the key had already been used (it is the same payment). 409 if the purchase is already paid or if
     * {@code purchaseVersion} is not the current one. {@code withholding} (optional) carries the concept and the base of
     * each tax withheld; what is withheld goes inside {@code amount} and the service calculates it with the rate on the
     * payment's date.
     */
    @PostMapping("/purchases/{purchaseId}/payments")
    @ResponseBodyType(RegisteredSupplierPaymentBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerPayment(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(IDEMPOTENCY_KEY + ": required");
            } else {
                key = validator.requireUuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            validator.onlyAllowed(json, PAYMENT_PROPERTIES);
            String amount = validator.requiredText(json, "amount");
            String paymentDate = validator.requiredText(json, "paymentDate");
            String method = validator.requiredText(json, "method");
            var withholding = PayableRestMapper.parseWithholding(validator, json);
            var builder = RegisterSupplierPaymentRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setAmount(amount == null ? "" : amount)
                .setPaymentDate(paymentDate == null ? "" : paymentDate)
                .setMethod(method == null ? SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED
                    : validator.enumParam("method", method, PayableRestMapper::parseMethod,
                        SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED, PayableRestMapper.METHODS))
                .setAccountId(validator.requiredUuid(json, "account"))
                .setReference(validator.optionalText(json, "reference"))
                .setNotes(validator.optionalText(json, "notes"))
                .setPurchaseVersion(validator.requiredLong(json, "purchaseVersion"))
                .setIdempotencyKey(key);
            if (withholding != null) {
                builder.setWithholding(withholding);
            }
            var request = builder.build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("RegisterSupplierPayment",
                observer -> client.registerSupplierPayment(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, PayableRestMapper::toRegistered);
        });
    }

    /**
     * Imports a batch of opening balances (Excel read in the browser): {@code rows}, between 1 and 100. All or nothing; it
     * skips those that already exist (same supplier and number), so repeating it does not duplicate. With
     * {@code validateOnly} it only checks.
     * It requires {@code PAYABLES_MANAGE}.
     */
    @PostMapping("/payables/opening-balances/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importOpeningBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = ImportOpeningPayablesRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, OPENING_PROPERTIES,
                    PayableGatewayController::openingPayable))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportOpeningPayables", observer -> client.importOpeningPayables(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportOpeningPayablesResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /** The service judges what is required: that way a file gets all its errors together. */
    private static OpeningPayable openingPayable(Map<String, Object> row, RequestValidator validator) {
        return OpeningPayable.newBuilder()
            .setSupplierTaxId(validator.optionalText(row, "supplierTaxId"))
            .setSupplierName(validator.optionalText(row, "supplierName"))
            .setType(validator.enumParam("type", validator.optionalText(row, "type"), PayableRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PayableRestMapper.TYPES))
            .setNumber(validator.optionalText(row, "number"))
            .setDocumentDate(validator.optionalText(row, "documentDate"))
            .setDueDate(validator.optionalText(row, "dueDate"))
            .setBalance(validator.optionalText(row, "balance"))
            .setItbis(validator.optionalText(row, "itbis"))
            .build();
    }

    /**
     * Deletes an opening balance without payments; it requires {@code PAYABLES_MANAGE}. 404 if it is not an opening balance;
     * 409 if it already has payments.
     */
    @DeleteMapping("/payables/opening-balances/{purchaseId}")
    @ResponseBodyType(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> deleteOpeningBalance(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = DeleteOpeningPayableRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setPurchaseId(purchaseId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("DeleteOpeningPayable", observer -> client.deleteOpeningPayable(request, authorization, observer),
            HttpStatus.OK, DELETED_MESSAGE, (DeleteOpeningPayableResponse response) -> null);
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
