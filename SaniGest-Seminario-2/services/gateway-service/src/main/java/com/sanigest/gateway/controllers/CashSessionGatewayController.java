package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CashSessionResponse;
import com.sanigest.contract.billing.v1.CashSessionStatus;
import com.sanigest.contract.billing.v1.CashTender;
import com.sanigest.contract.billing.v1.CloseSessionRequest;
import com.sanigest.contract.billing.v1.ExtendSessionRequest;
import com.sanigest.contract.billing.v1.GetCurrentSessionRequest;
import com.sanigest.contract.billing.v1.GetSessionRequest;
import com.sanigest.contract.billing.v1.ListSessionsRequest;
import com.sanigest.contract.billing.v1.OpenSessionRequest;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.RegisterCollectionRequest;
import com.sanigest.gateway.dtos.CashSessionBody;
import com.sanigest.gateway.dtos.CashSessionDetailBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.RegisteredCollectionBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CashRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.CashSessionServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * Cash register: a company's shifts and register collections. It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Billing Service, which validates the JWT and requires {@code PAYMENTS_CREATE}
 * (operating one's own shift) or {@code CASH_SESSIONS_READ} (seeing everyone's shifts). Only the form is validated
 * here: JSON types, required fields, enum values and allowed properties. The service validates amounts, balance,
 * versions and the excess. See docs/cash-api.md.
 * <p>
 * Opening, closing and collecting require {@code Idempotency-Key} (UUID): after a 504 the client can repeat them with
 * the same key and gets the already recorded result, without duplicating it.
 */
@RestController
@RequestMapping("/companies/{companyId}/cash-sessions")
public class CashSessionGatewayController {

    static final String CURRENT_MESSAGE = "Turno de caja obtenido";
    static final String LISTED_MESSAGE = "Turnos de caja obtenidos";
    static final String OPENED_MESSAGE = "Caja abierta correctamente";
    static final String EXTENDED_MESSAGE = "Turno extendido correctamente";
    static final String CLOSED_MESSAGE = "Caja cerrada correctamente";
    static final String COLLECTED_MESSAGE = "Cobro registrado correctamente";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_TENDERS = 5;
    static final Set<String> OPEN_PROPERTIES = Set.of("openingFloat", "durationHours");
    static final Set<String> EXTEND_PROPERTIES = Set.of("hours", "version");
    static final Set<String> CLOSE_PROPERTIES = Set.of("countedCash", "notes", "version");
    static final Set<String> COLLECTION_PROPERTIES = Set.of("invoiceId", "invoiceVersion", "tenders", "notes",
        "sessionVersion");
    static final Set<String> TENDER_PROPERTIES = Set.of("method", "account", "amount", "reference");

    private final CashSessionServiceClient client;

    public CashSessionGatewayController(CashSessionServiceClient client) {
        this.client = client;
    }

    /** The user's open shift; 404 if they have none. It requires {@code PAYMENTS_CREATE}. Safe to retry. */
    @GetMapping("/current")
    @Returns(value = CashSessionBody.class, nullable = true)
    public Mono<ResponseEntity<ApiResponse<?>>> current(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetCurrentSessionRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetCurrentSession", observer -> client.getCurrentSession(request, authorization, observer),
            HttpStatus.OK, CURRENT_MESSAGE, (CashSessionResponse response) -> CashRestMapper.session(response));
    }

    /**
     * History paginated by descending opening. Filters: {@code status} (OPEN, CLOSED), {@code from}/{@code to}
     * (YYYY-MM-DD on the opening) and {@code cashierId}. Without {@code CASH_SESSIONS_READ} it only returns one's
     * own.
     */
    @GetMapping
    @Returns(value = CashSessionBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "cashierId", required = false) String cashierId) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = ListSessionsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setStatus(shape.enumParam("status", status, CashRestMapper::parseStatus,
                CashSessionStatus.CASH_SESSION_STATUS_UNSPECIFIED, CashRestMapper.STATUSES))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setCashierId(cashierId == null || cashierId.isBlank() ? "" : shape.uuid("cashierId", cashierId.strip()))
            .build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListSessions", observer -> client.listSessions(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, CashRestMapper::sessions);
    }

    /** Record with {@code collections}; 404 if it does not exist or belongs to another cashier without {@code CASH_SESSIONS_READ}. */
    @GetMapping("/{sessionId}")
    @Returns(CashSessionDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetSessionRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setSessionId(sessionId).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetSession", observer -> client.getSession(request, authorization, observer),
            HttpStatus.OK, CURRENT_MESSAGE, CashRestMapper::detail);
    }

    /** Opens the user's shift with {@code openingFloat} (≥ 0) and {@code durationHours} (1 to 12). 201; 409 if they already have one open. */
    @PostMapping
    @Returns(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> open(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = key(shape, idempotencyKey);
            shape.onlyAllowed(json, OPEN_PROPERTIES);
            String openingFloat = shape.requiredText(json, "openingFloat");
            var request = OpenSessionRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setOpeningFloat(openingFloat == null ? "" : openingFloat)
                .setDurationHours(hours(shape, json, "durationHours"))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("OpenSession", observer -> client.openSession(request, authorization, observer),
                HttpStatus.CREATED, OPENED_MESSAGE, (CashSessionResponse response) -> CashRestMapper.session(response));
        });
    }

    /**
     * Adds {@code hours} to the expiry of one's own shift. Without {@code Idempotency-Key}: {@code version} prevents
     * adding them twice. 409 if it is closed, if it already expired, if it has no expiry or if the version is not the
     * current one.
     */
    @PostMapping("/{sessionId}/extend")
    @Returns(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> extend(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, EXTEND_PROPERTIES);
            var request = ExtendSessionRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setSessionId(sessionId).setHours(hours(shape, json, "hours"))
                .setVersion(shape.requiredLong(json, "version")).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("ExtendSession", observer -> client.extendSession(request, authorization, observer),
                HttpStatus.OK, EXTENDED_MESSAGE, (CashSessionResponse response) -> CashRestMapper.session(response));
        });
    }

    /** The service validates the range; here, that it is an integer that fits in the contract. */
    private static int hours(RequestShape shape, Map<String, Object> json, String field) {
        return (int) Math.clamp(shape.requiredLong(json, field), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /**
     * Count and closing of one's own shift, or of another cashier's if it expired and everyone's are visible: {@code countedCash}, {@code notes} (required if the difference
     * is not zero) and {@code version}. 200 with the closed shift; 409 if it is already closed or the version is not the current one.
     */
    @PostMapping("/{sessionId}/close")
    @Returns(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> close(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = key(shape, idempotencyKey);
            shape.onlyAllowed(json, CLOSE_PROPERTIES);
            String counted = shape.requiredText(json, "countedCash");
            var request = CloseSessionRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setSessionId(sessionId)
                .setCountedCash(counted == null ? "" : counted)
                .setNotes(shape.optionalText(json, "notes"))
                .setVersion(shape.requiredLong(json, "version"))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("CloseSession", observer -> client.closeSession(request, authorization, observer),
                HttpStatus.OK, CLOSED_MESSAGE, (CashSessionResponse response) -> CashRestMapper.session(response));
        });
    }

    /**
     * Register collection in one's own open shift. 201 with the collection, the new balance and the shift's totals, also
     * when the key had already been used. 409 if the invoice is already paid, if any version is not the current one or
     * if the shift is closed.
     */
    @PostMapping("/{sessionId}/collections")
    @Returns(RegisteredCollectionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> collect(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = key(shape, idempotencyKey);
            shape.onlyAllowed(json, COLLECTION_PROPERTIES);
            String invoiceId = shape.requiredText(json, "invoiceId");
            var request = RegisterCollectionRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setSessionId(sessionId)
                .setInvoiceId(invoiceId == null ? "" : shape.uuid("invoiceId", invoiceId))
                .setInvoiceVersion(shape.requiredLong(json, "invoiceVersion"))
                .setNotes(shape.optionalText(json, "notes"))
                .setSessionVersion(shape.requiredLong(json, "sessionVersion"))
                .setIdempotencyKey(key);
            var tenders = shape.objectList(json, "tenders", MAX_TENDERS);
            if (tenders.isEmpty() && !shape.hasProblems()) shape.add("tenders: Debe tener entre 1 y " + MAX_TENDERS + " medios de pago");
            for (int i = 0; i < tenders.size(); i++) {
                var tender = tenders.get(i);
                if (tender == null) continue;
                var nested = shape.nested("tenders[" + i + "]");
                nested.onlyAllowed(tender, TENDER_PROPERTIES);
                String method = nested.requiredText(tender, "method");
                String amount = nested.requiredText(tender, "amount");
                request.addTenders(CashTender.newBuilder()
                    .setMethod(method == null ? PaymentMethod.PAYMENT_METHOD_UNSPECIFIED
                        : nested.enumParam("method", method, ReceivableRestMapper::parseMethod,
                            PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, ReceivableRestMapper.METHODS))
                    .setAmount(amount == null ? "" : amount)
                    .setAccountId(nested.requiredUuid(tender, "account"))
                    .setReference(nested.optionalText(tender, "reference")));
            }
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var built = request.build();
            return unary("RegisterCollection", observer -> client.registerCollection(built, authorization, observer),
                HttpStatus.CREATED, COLLECTED_MESSAGE, CashRestMapper::registered);
        });
    }

    private static String key(RequestShape shape, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            return "";
        }
        return shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
