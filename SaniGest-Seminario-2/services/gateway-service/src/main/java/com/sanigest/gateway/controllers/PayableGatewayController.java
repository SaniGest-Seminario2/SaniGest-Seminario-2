package com.sanigest.gateway.controllers;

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
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.AgingPageBody;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.dtos.PayableBody;
import com.sanigest.gateway.dtos.PayablePageBody;
import com.sanigest.gateway.dtos.RegisteredSupplierPaymentBody;
import com.sanigest.gateway.dtos.SupplierAgingBody;
import com.sanigest.gateway.dtos.WithholdingRateBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.PayableRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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

    static final String LISTED_MESSAGE = "Cuentas por pagar obtenidas";
    static final String AGING_MESSAGE = "Antigüedad de saldos obtenida";
    static final String READ_MESSAGE = "Cuenta por pagar obtenida";
    static final String REGISTERED_MESSAGE = "Pago registrado correctamente";
    static final String CHECKED_MESSAGE = "Archivo comprobado";
    static final String IMPORTED_MESSAGE = "Importación completada";
    static final String DELETED_MESSAGE = "Saldo inicial eliminado";
    static final Set<String> OPENING_PROPERTIES = Set.of("supplierTaxId", "supplierName", "type", "number", "documentDate", "dueDate", "balance",
        "itbis");
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String RATES_MESSAGE = "Tasas de retención obtenidas";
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
    @Returns(PayablePageBody.class)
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
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestShape.MAX_QUERY_LENGTH) {
            shape.add("search: No debe superar " + RequestShape.MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListPayablesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, PayableRestMapper::parseStatus,
                PayableStatusFilter.PAYABLE_STATUS_FILTER_UNSPECIFIED, PayableRestMapper.STATUSES))
            .setAging(shape.enumParam("aging", aging, PayableRestMapper::parseAging,
                PayableAging.PAYABLE_AGING_UNSPECIFIED, PayableRestMapper.AGINGS))
            .setType(shape.enumParam("type", type, PayableRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PayableRestMapper.TYPES))
            .setSupplierId(supplierId == null || supplierId.isBlank() ? ""
                : shape.uuid("supplierId", supplierId.strip()))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setIncludePaid(shape.enumParam("includePaid", includePaid, PayableRestMapper::parseBoolean,
                Boolean.FALSE, PayableRestMapper.BOOLEANS))
            .setSort(shape.enumParam("sort", sort, PayableRestMapper::parseSort,
                PayableSort.PAYABLE_SORT_UNSPECIFIED, PayableRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListPayables", observer -> client.listPayables(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, PayableRestMapper::payables);
    }

    /**
     * Aging of balances: one row per supplier with a balance, from highest to lowest, and the total in
     * {@code summary}; it requires {@code PAYABLES_READ}. Safe to retry.
     */
    @GetMapping("/payables/by-supplier")
    @Returns(value = SupplierAgingBody.class, in = AgingPageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> bySupplier(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListPayablesBySupplierRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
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
    @Returns(PayableBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetPayableRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetPayable", observer -> client.getPayable(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, PayableRestMapper::detail);
    }

    /**
     * Withholding rates with the date from which each one applies, earlier ones included; it requires
     * {@code PAYABLES_READ}.
     * Safe to retry.
     */
    @GetMapping("/withholding-rates")
    @Returns(value = WithholdingRateBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> withholdingRates(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListWithholdingRatesRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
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
    @Returns(RegisteredSupplierPaymentBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerPayment(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                key = shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            shape.onlyAllowed(json, PAYMENT_PROPERTIES);
            String amount = shape.requiredText(json, "amount");
            String paymentDate = shape.requiredText(json, "paymentDate");
            String method = shape.requiredText(json, "method");
            var withholding = PayableRestMapper.withholding(shape, json);
            var builder = RegisterSupplierPaymentRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setAmount(amount == null ? "" : amount)
                .setPaymentDate(paymentDate == null ? "" : paymentDate)
                .setMethod(method == null ? SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED
                    : shape.enumParam("method", method, PayableRestMapper::parseMethod,
                        SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED, PayableRestMapper.METHODS))
                .setAccountId(shape.requiredUuid(json, "account"))
                .setReference(shape.optionalText(json, "reference"))
                .setNotes(shape.optionalText(json, "notes"))
                .setPurchaseVersion(shape.requiredLong(json, "purchaseVersion"))
                .setIdempotencyKey(key);
            if (withholding != null) {
                builder.setWithholding(withholding);
            }
            var request = builder.build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("RegisterSupplierPayment",
                observer -> client.registerSupplierPayment(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, PayableRestMapper::registered);
        });
    }

    /**
     * Imports a batch of opening balances (Excel read in the browser): {@code rows}, between 1 and 100. All or nothing; it
     * skips those that already exist (same supplier and number), so repeating it does not duplicate. With
     * {@code validateOnly} it only checks.
     * It requires {@code PAYABLES_MANAGE}.
     */
    @PostMapping("/payables/opening-balances/import")
    @Returns(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importOpeningBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = ImportOpeningPayablesRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, OPENING_PROPERTIES,
                    PayableGatewayController::openingPayable))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ImportOpeningPayables", observer -> client.importOpeningPayables(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportOpeningPayablesResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /** The service judges what is required: that way a file gets all its errors together. */
    private static OpeningPayable openingPayable(Map<String, Object> row, RequestShape shape) {
        return OpeningPayable.newBuilder()
            .setSupplierTaxId(shape.optionalText(row, "supplierTaxId"))
            .setSupplierName(shape.optionalText(row, "supplierName"))
            .setType(shape.enumParam("type", shape.optionalText(row, "type"), PayableRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PayableRestMapper.TYPES))
            .setNumber(shape.optionalText(row, "number"))
            .setDocumentDate(shape.optionalText(row, "documentDate"))
            .setDueDate(shape.optionalText(row, "dueDate"))
            .setBalance(shape.optionalText(row, "balance"))
            .setItbis(shape.optionalText(row, "itbis"))
            .build();
    }

    /**
     * Deletes an opening balance without payments; it requires {@code PAYABLES_MANAGE}. 404 if it is not an opening balance;
     * 409 if it already has payments.
     */
    @DeleteMapping("/payables/opening-balances/{purchaseId}")
    @Returns(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> deleteOpeningBalance(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = DeleteOpeningPayableRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setPurchaseId(purchaseId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("DeleteOpeningPayable", observer -> client.deleteOpeningPayable(request, authorization, observer),
            HttpStatus.OK, DELETED_MESSAGE, (DeleteOpeningPayableResponse r) -> null);
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
