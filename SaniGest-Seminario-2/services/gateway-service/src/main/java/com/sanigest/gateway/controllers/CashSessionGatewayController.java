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
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CashRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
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
 * Caja: turnos y cobros en caja de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a
 * Billing Service, que valida el JWT y exige {@code PAYMENTS_CREATE} (operar el turno propio) o
 * {@code CASH_SESSIONS_READ} (ver los turnos de todos). Aquí solo se valida la forma: tipos JSON, obligatorios, valores
 * de enums y propiedades permitidas. Importes, saldo, versiones y el excedente los valida el servicio. Ver
 * docs/cash-api.md.
 * <p>
 * Abrir, cerrar y cobrar exigen {@code Idempotency-Key} (UUID): tras un 504 el cliente puede repetirlos con la misma
 * clave y recibe el resultado ya registrado, sin duplicarlo.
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

    /** El turno abierto del usuario; 404 si no tiene. Exige {@code PAYMENTS_CREATE}. Segura de reintentar. */
    @GetMapping("/current")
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
     * Historial paginado por apertura descendente. Filtros: {@code status} (OPEN, CLOSED), {@code from}/{@code to}
     * (AAAA-MM-DD sobre la apertura) y {@code cashierId}. Sin {@code CASH_SESSIONS_READ} solo devuelve los propios.
     */
    @GetMapping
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

    /** Ficha con {@code collections}; 404 si no existe o es de otro cajero sin {@code CASH_SESSIONS_READ}. */
    @GetMapping("/{sessionId}")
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

    /** Abre el turno del usuario con {@code openingFloat} (≥ 0) y {@code durationHours} (1 a 12). 201; 409 si ya tiene uno abierto. */
    @PostMapping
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
     * Suma {@code hours} al vencimiento del turno propio. Sin {@code Idempotency-Key}: {@code version} impide sumarlas dos
     * veces. 409 si está cerrado, si ya venció, si no tiene vencimiento o si la versión no es la vigente.
     */
    @PostMapping("/{sessionId}/extend")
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

    /** El rango lo valida el servicio; aquí, que sea un entero que quepa en el contrato. */
    private static int hours(RequestShape shape, Map<String, Object> json, String field) {
        return (int) Math.clamp(shape.requiredLong(json, field), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /**
     * Arqueo y cierre del turno propio, o del de otro cajero si venció y se ven los de todos: {@code countedCash}, {@code notes} (obligatorias si la diferencia no es cero) y
     * {@code version}. 200 con el turno cerrado; 409 si ya está cerrado o la versión no es la vigente.
     */
    @PostMapping("/{sessionId}/close")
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
     * Cobro en caja en el turno abierto propio. 201 con el cobro, el nuevo saldo y los totales del turno, también cuando
     * la clave ya se había usado. 409 si la factura ya está pagada, si alguna versión no es la vigente o si el turno
     * está cerrado.
     */
    @PostMapping("/{sessionId}/collections")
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
