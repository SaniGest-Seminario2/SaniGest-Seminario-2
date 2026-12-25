package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.file;
import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.google.protobuf.ByteString;
import com.sanigest.contract.billing.v1.AttachSupportRequest;
import com.sanigest.contract.billing.v1.GetMovementRequest;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.grpc.GatewayGrpcCalls.FileBody;
import com.sanigest.gateway.mappers.MovementRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * API REST de ingresos y egresos ({@code /companies/{companyId}/movements}): cobros de facturas, pagos a proveedores y
 * movimientos manuales. Reenvía el JWT a Billing Service, que autoriza con {@code FINANCE_READ} (listado, detalle y
 * descarga del soporte), {@code FINANCE_MANAGE} (registrar, anular y adjuntar) y {@code REPORTS_EXPORT} (exportar). Aquí solo se valida la forma:
 * tipos JSON, obligatorios, valores de enums y propiedades permitidas; las reglas por tipo son del servicio. Ver docs/movement-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/movements")
public class MovementGatewayController {

    static final String LISTED_MESSAGE = "Movimientos obtenidos";
    static final String FOUND_MESSAGE = "Movimiento obtenido";
    static final String REGISTERED_MESSAGE = "Movimiento registrado correctamente";
    static final String VOIDED_MESSAGE = "Movimiento anulado correctamente";
    static final String ATTACHED_MESSAGE = "Soporte guardado correctamente";
    static final String EXPORT_FILE = "movimientos.csv";
    static final Set<String> VOID_PROPERTIES = Set.of("reason");
    static final List<String> SUPPORT_TYPES = List.of("application/pdf", "image/png", "image/jpeg");
    static final int MAX_SUPPORT_BYTES = 5 * 1024 * 1024;
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_TEXT = 100;
    static final Set<String> MOVEMENT_PROPERTIES = Set.of("type", "date", "category", "concept", "method", "account",
        "destinationAccount", "party", "reference", "amount", "notes");

    private final MovementServiceClient client;

    public MovementGatewayController(MovementServiceClient client) {
        this.client = client;
    }

    /**
     * Página del más reciente al más antiguo, con {@code summary} de todo el filtro. {@code search} busca en número,
     * concepto y referencia; {@code from}/{@code to} van sobre la fecha del movimiento. Segura de reintentar.
     */
    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "origin", required = false) String origin,
            @RequestParam(value = "method", required = false) String method,
            @RequestParam(value = "category", required = false) String category) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = filter(shape, companyId, search, from, to, type, origin, method, category)
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListMovements", observer -> client.listMovements(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, MovementRestMapper::movements);
    }

    /**
     * CSV de todo el filtro del listado, con {@code REPORTS_EXPORT}. 400 si supera el máximo de filas. Los errores
     * llegan como {@link ApiResponse}.
     */
    @GetMapping("/export")
    public Mono<ResponseEntity<?>> export(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "origin", required = false) String origin,
            @RequestParam(value = "method", required = false) String method,
            @RequestParam(value = "category", required = false) String category) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = filter(shape, companyId, search, from, to, type, origin, method, category).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return file("ExportMovements", observer -> client.exportMovements(request, authorization, observer),
            (MovementExport r) -> new FileBody(EXPORT_FILE, "text/csv;charset=UTF-8", r.getContent().toByteArray()));
    }

    private static ListMovementsRequest.Builder filter(RequestShape shape, String companyId, String search, String from,
            String to, String type, String origin, String method, String category) {
        return ListMovementsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setQuery(text(shape, "search", search))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setType(shape.enumParam("type", type, MovementRestMapper::parseType,
                MovementType.MOVEMENT_TYPE_UNSPECIFIED, MovementRestMapper.TYPES))
            .setOrigin(shape.enumParam("origin", origin, MovementRestMapper::parseOrigin,
                MovementOrigin.MOVEMENT_ORIGIN_UNSPECIFIED, MovementRestMapper.ORIGINS))
            .setMethod(shape.enumParam("method", method, ReceivableRestMapper::parseMethod,
                PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, ReceivableRestMapper.METHODS))
            .setCategory(text(shape, "category", category));
    }

    /** Detalle; 404 si no existe, es de otra empresa o el id no es un UUID. Segura de reintentar. */
    @GetMapping("/{movementId}")
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetMovementRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setMovementId(movementId).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetMovement", observer -> client.getMovement(request, authorization, observer),
            HttpStatus.OK, FOUND_MESSAGE, MovementRestMapper::detail);
    }

    /**
     * Registra un movimiento manual. Exige {@code Idempotency-Key} (UUID). 201 con el detalle, también cuando la clave
     * ya se había usado: tras un 504 el cliente puede repetirlo con la misma clave, sin duplicarlo.
     */
    @PostMapping
    public Mono<ResponseEntity<ApiResponse<?>>> register(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = key(shape, idempotencyKey);
            shape.onlyAllowed(json, MOVEMENT_PROPERTIES);
            var request = RegisterMovementRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setType(shape.enumParam("type", required(shape, json, "type"), MovementRestMapper::parseType,
                    MovementType.MOVEMENT_TYPE_UNSPECIFIED, MovementRestMapper.TYPES))
                .setDate(required(shape, json, "date"))
                .setCategory(shape.optionalText(json, "category"))
                .setConcept(required(shape, json, "concept"))
                .setMethod(shape.enumParam("method", shape.optionalText(json, "method"),
                    ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                    ReceivableRestMapper.METHODS))
                .setAccountId(shape.requiredUuid(json, "account"))
                .setDestinationAccountId(shape.optionalUuid(json, "destinationAccount"))
                .setParty(shape.optionalText(json, "party"))
                .setReference(shape.optionalText(json, "reference"))
                .setAmount(required(shape, json, "amount"))
                .setNotes(shape.optionalText(json, "notes"))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("RegisterMovement", observer -> client.registerMovement(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, MovementRestMapper::detail);
        });
    }

    /** Anula un movimiento manual con {@code reason}. 409 si ya estaba anulado; 400 si no es manual. */
    @PostMapping("/{movementId}/void")
    public Mono<ResponseEntity<ApiResponse<?>>> voidMovement(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, VOID_PROPERTIES);
            var request = VoidMovementRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setMovementId(movementId).setReason(required(shape, json, "reason")).build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("VoidMovement", observer -> client.voidMovement(request, authorization, observer),
                HttpStatus.OK, VOIDED_MESSAGE, MovementRestMapper::detail);
        });
    }

    /**
     * Guarda o reemplaza el soporte de un movimiento manual. El cuerpo es el archivo tal cual, con su
     * {@code Content-Type}; el nombre va en {@code fileName}. 413 por encima de 5 MB, sin leer el resto; 415 si el tipo no
     * se admite; 409 si el movimiento está anulado. Repetirla da el mismo resultado.
     */
    @PutMapping("/{movementId}/support")
    public Mono<ResponseEntity<ApiResponse<?>>> attachSupport(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
            @RequestParam(value = "fileName", required = false) String fileName, ServerHttpRequest http) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        if (contentType == null || !SUPPORT_TYPES.contains(contentType)) {
            return Mono.just(GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(),
                "Tipo de contenido no soportado", "Content-Type: Debe ser " + String.join(", ", SUPPORT_TYPES)));
        }
        var shape = new RequestShape();
        var request = AttachSupportRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setMovementId(movementId).setContentType(contentType).setFileName(fileName == null ? "" : fileName);
        if (fileName == null || fileName.isBlank()) shape.add("fileName: Es obligatorio");
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return DataBufferUtils.join(http.getBody(), MAX_SUPPORT_BYTES)
            .map(MovementGatewayController::content)
            .defaultIfEmpty(ByteString.EMPTY)
            .flatMap(content -> unary("AttachSupport",
                observer -> client.attachSupport(request.setContent(content).build(), authorization, observer),
                HttpStatus.OK, ATTACHED_MESSAGE, MovementRestMapper::detail))
            .onErrorResume(DataBufferLimitException.class, e -> Mono.just(GatewayGrpcCalls.error(
                HttpStatus.CONTENT_TOO_LARGE.value(), "El archivo supera el máximo de 5 MB", null)));
    }

    private static ByteString content(DataBuffer buffer) {
        try (var input = buffer.asInputStream(true)) {
            return ByteString.readFrom(input);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** El archivo del soporte, como descarga; 404 si no tiene. */
    @GetMapping("/{movementId}/support")
    public Mono<ResponseEntity<?>> support(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetMovementRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setMovementId(movementId).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return file("GetSupport", observer -> client.getSupport(request, authorization, observer),
            (SupportFile f) -> new FileBody(f.getFileName(), f.getContentType(), f.getContent().toByteArray()));
    }

    private static String required(RequestShape shape, Map<String, Object> json, String field) {
        String value = shape.requiredText(json, field);
        return value == null ? "" : value;
    }

    private static String text(RequestShape shape, String field, String value) {
        if (value == null) return "";
        String text = value.strip();
        if (text.length() > MAX_TEXT) shape.add(field + ": No debe superar " + MAX_TEXT + " caracteres");
        return text;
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
