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
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.PayableRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.PayableServiceClient;
import com.sanigest.http.response.ApiResponse;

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
 * Cuentas por pagar y pagos a proveedores de una empresa. No autentica ni autoriza: reenvía el header
 * {@code Authorization} a Purchasing Service, que valida el JWT y exige {@code PAYABLES_READ} (listado y ficha) o
 * {@code PAYABLES_MANAGE} (registrar un pago), más el permiso de lectura del tipo ({@code PURCHASES_READ} o
 * {@code EXPENSES_READ}). Aquí solo se valida la forma: tipos JSON, obligatorios, valores de enums y propiedades
 * permitidas. Importes, fechas, saldo y versión los valida el servicio. Espejo de {@link ReceivableGatewayController};
 * ver docs/payable-api.md.
 * <p>
 * El pago exige {@code Idempotency-Key} (UUID): tras un 504 el cliente puede repetirlo con la misma clave y recibe el
 * pago ya registrado, sin duplicarlo.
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
    static final int MAX_QUERY_LENGTH = 100;
    static final String RATES_MESSAGE = "Tasas de retención obtenidas";
    static final Set<String> PAYMENT_PROPERTIES = Set.of("amount", "paymentDate", "method", "account", "reference", "notes",
        "purchaseVersion", "withholding");

    private final PayableServiceClient client;

    public PayableGatewayController(PayableServiceClient client) {
        this.client = client;
    }

    /**
     * Listado paginado con {@code summary}. Filtros: {@code search}, {@code status} (PENDING, PARTIAL, PAID, OVERDUE),
     * {@code aging} (CURRENT, D1_30, D31_60, D61_90, D90_PLUS), {@code type} (PURCHASE, EXPENSE, ASSET),
     * {@code supplierId}, {@code from}/{@code to} (AAAA-MM-DD sobre el vencimiento), {@code includePaid} y
     * {@code sort} ({@code dueDate} por defecto, {@code -dueDate} o {@code -balance}). Sin {@code status}, las pagadas
     * se excluyen salvo con {@code includePaid=true}. Lectura sin efectos: segura de reintentar.
     */
    @GetMapping("/payables")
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
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("search: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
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
     * Antigüedad de saldos: una fila por proveedor con saldo, de mayor a menor, y el total en {@code summary}; exige
     * {@code PAYABLES_READ}. Segura de reintentar.
     */
    @GetMapping("/payables/by-supplier")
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
     * Ficha con {@code purchaseVersion} y el historial de pagos. 404 si el registro no existe, es un borrador, es de
     * contado o el id no es un UUID; 403 si su tipo no es legible para el usuario. Segura de reintentar.
     */
    @GetMapping("/payables/{purchaseId}")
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
     * Tasas de retención con la fecha desde la que rige cada una, también las anteriores; exige {@code PAYABLES_READ}.
     * Segura de reintentar.
     */
    @GetMapping("/withholding-rates")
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
     * Registra un pago al proveedor; exige {@code PAYABLES_MANAGE}. Responde 201 con el pago y el nuevo saldo, también
     * cuando la clave ya se había usado (es el mismo pago). 409 si la compra ya está pagada o si
     * {@code purchaseVersion} no es la vigente. {@code withholding} (opcional) lleva el concepto y la base de cada impuesto
     * que se retiene; lo retenido va dentro de {@code amount} y lo calcula el servicio con la tasa de la fecha del pago.
     */
    @PostMapping("/purchases/{purchaseId}/payments")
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
     * Importa un lote de saldos iniciales (Excel leído en el navegador): {@code rows}, entre 1 y 100. Todo o nada; omite
     * los que ya existen (mismo proveedor y número), así que repetirla no duplica. Con {@code validateOnly} solo comprueba.
     * Exige {@code PAYABLES_MANAGE}.
     */
    @PostMapping("/payables/opening-balances/import")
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

    /** La obligatoriedad la juzga el servicio: así un archivo recibe todos sus errores juntos. */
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
     * Borra un saldo inicial sin pagos; exige {@code PAYABLES_MANAGE}. 404 si no es un saldo inicial; 409 si ya tiene pagos.
     */
    @DeleteMapping("/payables/opening-balances/{purchaseId}")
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
