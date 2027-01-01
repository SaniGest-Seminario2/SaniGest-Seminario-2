package com.sanigest.gateway.controllers.cash;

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
import com.sanigest.gateway.dtos.cash.CashSessionBody;
import com.sanigest.gateway.dtos.cash.CashSessionDetailBody;
import com.sanigest.gateway.dtos.cash.RegisteredCollectionBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.cash.CashRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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

    static final String CURRENT_MESSAGE = "Cash shift retrieved";
    static final String LISTED_MESSAGE = "Cash shifts retrieved";
    static final String OPENED_MESSAGE = "Cash shift opened";
    static final String EXTENDED_MESSAGE = "Shift extended";
    static final String CLOSED_MESSAGE = "Cash shift closed";
    static final String COLLECTED_MESSAGE = "Collection recorded";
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
    @ResponseBodyType(value = CashSessionBody.class, nullable = true)
    public Mono<ResponseEntity<ApiResponse<?>>> getCurrent(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetCurrentSessionRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetCurrentSession", observer -> client.getCurrentSession(request, authorization, observer),
            HttpStatus.OK, CURRENT_MESSAGE, (CashSessionResponse response) -> CashRestMapper.toSession(response));
    }

    /**
     * History paginated by descending opening. Filters: {@code status} (OPEN, CLOSED), {@code from}/{@code to}
     * (YYYY-MM-DD on the opening) and {@code cashierId}. Without {@code CASH_SESSIONS_READ} it only returns one's
     * own.
     */
    @GetMapping
    @ResponseBodyType(value = CashSessionBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "cashierId", required = false) String cashierId) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ListSessionsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setStatus(validator.enumParam("status", status, CashRestMapper::parseStatus,
                CashSessionStatus.CASH_SESSION_STATUS_UNSPECIFIED, CashRestMapper.STATUSES))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setCashierId(cashierId == null || cashierId.isBlank() ? ""
                : validator.requireUuid("cashierId", cashierId.strip()))
            .build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListSessions", observer -> client.listSessions(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, CashRestMapper::toSessions);
    }

    /** Record with {@code collections}; 404 if it does not exist or belongs to another cashier without {@code CASH_SESSIONS_READ}. */
    @GetMapping("/{sessionId}")
    @ResponseBodyType(CashSessionDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetSessionRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setSessionId(sessionId).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetSession", observer -> client.getSession(request, authorization, observer),
            HttpStatus.OK, CURRENT_MESSAGE, CashRestMapper::toDetail);
    }

    /** Opens the user's shift with {@code openingFloat} (≥ 0) and {@code durationHours} (1 to 12). 201; 409 if they already have one open. */
    @PostMapping
    @ResponseBodyType(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> open(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = requireIdempotencyKey(validator, idempotencyKey);
            validator.onlyAllowed(json, OPEN_PROPERTIES);
            String openingFloat = validator.requiredText(json, "openingFloat");
            var request = OpenSessionRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setOpeningFloat(openingFloat == null ? "" : openingFloat)
                .setDurationHours(parseHours(validator, json, "durationHours"))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("OpenSession", observer -> client.openSession(request, authorization, observer),
                HttpStatus.CREATED, OPENED_MESSAGE,
                (CashSessionResponse response) -> CashRestMapper.toSession(response));
        });
    }

    /**
     * Adds {@code hours} to the expiry of one's own shift. Without {@code Idempotency-Key}: {@code version} prevents
     * adding them twice. 409 if it is closed, if it already expired, if it has no expiry or if the version is not the
     * current one.
     */
    @PostMapping("/{sessionId}/extend")
    @ResponseBodyType(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> extend(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, EXTEND_PROPERTIES);
            var request = ExtendSessionRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setSessionId(sessionId).setHours(parseHours(validator, json, "hours"))
                .setVersion(validator.requiredLong(json, "version")).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("ExtendSession", observer -> client.extendSession(request, authorization, observer),
                HttpStatus.OK, EXTENDED_MESSAGE, (CashSessionResponse response) -> CashRestMapper.toSession(response));
        });
    }

    /** The service validates the range; here, that it is an integer that fits in the contract. */
    private static int parseHours(RequestValidator validator, Map<String, Object> json, String field) {
        return (int) Math.clamp(validator.requiredLong(json, field), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /**
     * Count and closing of one's own shift, or of another cashier's if it expired and everyone's are visible: {@code countedCash}, {@code notes} (required if the difference
     * is not zero) and {@code version}. 200 with the closed shift; 409 if it is already closed or the version is not the current one.
     */
    @PostMapping("/{sessionId}/close")
    @ResponseBodyType(CashSessionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> close(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = requireIdempotencyKey(validator, idempotencyKey);
            validator.onlyAllowed(json, CLOSE_PROPERTIES);
            String counted = validator.requiredText(json, "countedCash");
            var request = CloseSessionRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setSessionId(sessionId)
                .setCountedCash(counted == null ? "" : counted)
                .setNotes(validator.optionalText(json, "notes"))
                .setVersion(validator.requiredLong(json, "version"))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("CloseSession", observer -> client.closeSession(request, authorization, observer),
                HttpStatus.OK, CLOSED_MESSAGE, (CashSessionResponse response) -> CashRestMapper.toSession(response));
        });
    }

    /**
     * Register collection in one's own open shift. 201 with the collection, the new balance and the shift's totals, also
     * when the key had already been used. 409 if the invoice is already paid, if any version is not the current one or
     * if the shift is closed.
     */
    @PostMapping("/{sessionId}/collections")
    @ResponseBodyType(RegisteredCollectionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> collect(@PathVariable("companyId") String companyId,
            @PathVariable("sessionId") String sessionId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = requireIdempotencyKey(validator, idempotencyKey);
            validator.onlyAllowed(json, COLLECTION_PROPERTIES);
            String invoiceId = validator.requiredText(json, "invoiceId");
            var request = RegisterCollectionRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setSessionId(sessionId)
                .setInvoiceId(invoiceId == null ? "" : validator.requireUuid("invoiceId", invoiceId))
                .setInvoiceVersion(validator.requiredLong(json, "invoiceVersion"))
                .setNotes(validator.optionalText(json, "notes"))
                .setSessionVersion(validator.requiredLong(json, "sessionVersion"))
                .setIdempotencyKey(key);
            var tenders = validator.objectList(json, "tenders", MAX_TENDERS);
            if (tenders.isEmpty() && !validator.hasProblems()) validator.add("tenders: tendersCount(min=1|max="
                + MAX_TENDERS + ")");
            for (int i = 0; i < tenders.size(); i++) {
                var tender = tenders.get(i);
                if (tender == null) continue;
                var nested = validator.atPath("tenders[" + i + "]");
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
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var built = request.build();
            return unary("RegisterCollection", observer -> client.registerCollection(built, authorization, observer),
                HttpStatus.CREATED, COLLECTED_MESSAGE, CashRestMapper::toRegistered);
        });
    }

    private static String requireIdempotencyKey(RequestValidator validator, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            validator.add(IDEMPOTENCY_KEY + ": required");
            return "";
        }
        return validator.requireUuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
