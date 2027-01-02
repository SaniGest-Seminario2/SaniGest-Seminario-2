package com.sanigest.gateway.controllers.movement;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.fileResponse;
import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.google.protobuf.ByteString;
import com.sanigest.contract.billing.v1.AttachSupportRequest;
import com.sanigest.contract.billing.v1.ExportMovementsRequest;
import com.sanigest.contract.billing.v1.GetMovementRequest;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementTaxType;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
import com.sanigest.gateway.dtos.movement.MovementDetailBody;
import com.sanigest.gateway.dtos.movement.MovementPageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.grpc.GatewayGrpcCalls.FileBody;
import com.sanigest.gateway.mappers.movement.MovementRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.utils.text.Languages;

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
 * REST API of income and expenses ({@code /companies/{companyId}/movements}): invoice collections, supplier payments and manual movements. It
 * forwards the JWT to Billing Service, which authorizes with {@code FINANCE_READ} (list, detail and download of the supporting document),
 * {@code FINANCE_MANAGE} (recording, voiding and attaching) and {@code REPORTS_EXPORT} (exporting). Only the form is validated here: JSON types,
 * required fields, enum values and allowed properties; the rules per type belong to the service.
 */
@RestController
@RequestMapping("/companies/{companyId}/movements")
public class MovementGatewayController {

    static final String LISTED_MESSAGE = "Movements retrieved";
    static final String FOUND_MESSAGE = "Movement retrieved";
    static final String REGISTERED_MESSAGE = "Movement recorded";
    static final String VOIDED_MESSAGE = "Movement voided";
    static final String ATTACHED_MESSAGE = "Document saved";
    static final String EXPORT_FILE = "movimientos.csv";
    static final Set<String> VOID_PROPERTIES = Set.of("reason");
    static final List<String> SUPPORT_TYPES = List.of("application/pdf", "image/png", "image/jpeg");
    static final int MAX_SUPPORT_BYTES = 5 * 1024 * 1024;
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_TEXT = 100;
    static final Set<String> MOVEMENT_PROPERTIES = Set.of("type", "date", "category", "concept", "method", "account",
        "destinationAccount", "party", "reference", "amount", "notes", "taxType");

    private final MovementServiceClient client;

    public MovementGatewayController(MovementServiceClient client) {
        this.client = client;
    }

    /**
     * Page from most recent to oldest, with the {@code summary} of the whole filter. {@code search} searches number,
     * concept, reference and category by its name in any language; {@code from}/{@code to} are on the movement's date. Safe to retry.
     */
    @GetMapping
    @ResponseBodyType(MovementPageBody.class)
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
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = filter(validator, companyId, search, from, to, type, origin, method, category)
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListMovements", observer -> client.listMovements(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, MovementRestMapper::toMovements);
    }

    /**
     * CSV of the list's whole filter, in the reader's {@code language}, with {@code REPORTS_EXPORT}. 400 if it exceeds the maximum number of rows.
     * The errors arrive as {@link ApiResponse}.
     */
    @GetMapping("/export")
    @ResponseBodyType(byte[].class)
    public Mono<ResponseEntity<?>> export(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "origin", required = false) String origin,
            @RequestParam(value = "method", required = false) String method,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "language", required = false) String language) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        if (language == null || language.isBlank()) validator.add("language: required");
        var request = ExportMovementsRequest.newBuilder()
            .setFilter(filter(validator, companyId, search, from, to, type, origin, method, category))
            .setLanguage(validator.enumParam("language", language,
                candidate -> Languages.SUPPORTED.contains(candidate) ? candidate : null, "",
                String.join(", ", Languages.SUPPORTED)))
            .build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return fileResponse("ExportMovements", observer -> client.exportMovements(request, authorization, observer),
            (MovementExport movementExport) -> new FileBody(EXPORT_FILE, "text/csv;charset=UTF-8",
                movementExport.getContent().toByteArray()));
    }

    private static ListMovementsRequest.Builder filter(RequestValidator validator, String companyId, String search,
        String from,
            String to, String type, String origin, String method, String category) {
        return ListMovementsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setQuery(parseText(validator, "search", search))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setType(validator.enumParam("type", type, MovementRestMapper::parseType,
                MovementType.MOVEMENT_TYPE_UNSPECIFIED, MovementRestMapper.TYPES))
            .setOrigin(validator.enumParam("origin", origin, MovementRestMapper::parseOrigin,
                MovementOrigin.MOVEMENT_ORIGIN_UNSPECIFIED, MovementRestMapper.ORIGINS))
            .setMethod(validator.enumParam("method", method, ReceivableRestMapper::parseMethod,
                PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, ReceivableRestMapper.METHODS))
            .setCategory(validator.enumParam("category", category, MovementRestMapper::parseCategory,
                MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED, MovementRestMapper.CATEGORIES));
    }

    /** Detail; 404 if it does not exist, belongs to another company or the id is not a UUID. Safe to retry. */
    @GetMapping("/{movementId}")
    @ResponseBodyType(MovementDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetMovementRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setMovementId(movementId).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetMovement", observer -> client.getMovement(request, authorization, observer),
            HttpStatus.OK, FOUND_MESSAGE, MovementRestMapper::toDetail);
    }

    /**
     * Records a manual movement. It requires {@code Idempotency-Key} (UUID). 201 with the detail, also when the key
     * had already been used: after a 504 the client can repeat it with the same key, without duplicating it.
     */
    @PostMapping
    @ResponseBodyType(MovementDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> register(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = requireIdempotencyKey(validator, idempotencyKey);
            validator.onlyAllowed(json, MOVEMENT_PROPERTIES);
            var request = RegisterMovementRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setType(validator.enumParam("type", requireText(validator, json, "type"),
                    MovementRestMapper::parseType,
                    MovementType.MOVEMENT_TYPE_UNSPECIFIED, MovementRestMapper.TYPES))
                .setDate(requireText(validator, json, "date"))
                .setCategory(validator.enumParam("category", validator.optionalText(json, "category"),
                    MovementRestMapper::parseCategory, MovementCategory.MOVEMENT_CATEGORY_UNSPECIFIED,
                    MovementRestMapper.CATEGORIES))
                .setTaxType(validator.enumParam("taxType", validator.optionalText(json, "taxType"),
                    MovementRestMapper::parseTaxType, MovementTaxType.MOVEMENT_TAX_TYPE_UNSPECIFIED,
                    MovementRestMapper.TAX_TYPES))
                .setConcept(requireText(validator, json, "concept"))
                .setMethod(validator.enumParam("method", validator.optionalText(json, "method"),
                    ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                    ReceivableRestMapper.METHODS))
                .setAccountId(validator.requiredUuid(json, "account"))
                .setDestinationAccountId(validator.optionalUuid(json, "destinationAccount"))
                .setParty(validator.optionalText(json, "party"))
                .setReference(validator.optionalText(json, "reference"))
                .setAmount(requireText(validator, json, "amount"))
                .setNotes(validator.optionalText(json, "notes"))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("RegisterMovement", observer -> client.registerMovement(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, MovementRestMapper::toDetail);
        });
    }

    /** Voids a manual movement with {@code reason}. 409 if it was already voided; 400 if it is not manual. */
    @PostMapping("/{movementId}/void")
    @ResponseBodyType(MovementDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voidMovement(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, VOID_PROPERTIES);
            var request = VoidMovementRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setMovementId(movementId).setReason(requireText(validator, json, "reason")).build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("VoidMovement", observer -> client.voidMovement(request, authorization, observer),
                HttpStatus.OK, VOIDED_MESSAGE, MovementRestMapper::toDetail);
        });
    }

    /**
     * Saves or replaces a manual movement's supporting document. The body is the file as is, with its
     * {@code Content-Type}; the name goes in {@code fileName}. 413 above 5 MB, without reading the rest; 415 if the type
     * is not accepted; 409 if the movement is voided. Repeating it gives the same result.
     */
    @PutMapping("/{movementId}/support")
    @ResponseBodyType(MovementDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> attachSupport(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
            @RequestParam(value = "fileName", required = false) String fileName, ServerHttpRequest http) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        if (contentType == null || !SUPPORT_TYPES.contains(contentType)) {
            return Mono.just(GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(),
                "Unsupported content type", "Content-Type: contentTypes(types=" + String.join(", ", SUPPORT_TYPES) + ")"));
        }
        var validator = new RequestValidator();
        var request = AttachSupportRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setMovementId(movementId).setContentType(contentType).setFileName(fileName == null ? "" : fileName);
        if (fileName == null || fileName.isBlank()) validator.add("fileName: required");
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return DataBufferUtils.join(http.getBody(), MAX_SUPPORT_BYTES)
            .map(MovementGatewayController::toByteString)
            .defaultIfEmpty(ByteString.EMPTY)
            .flatMap(content -> unary("AttachSupport",
                observer -> client.attachSupport(request.setContent(content).build(), authorization, observer),
                HttpStatus.OK, ATTACHED_MESSAGE, MovementRestMapper::toDetail))
            .onErrorResume(DataBufferLimitException.class, exception -> Mono.just(GatewayGrpcCalls.errorResponse(
                HttpStatus.CONTENT_TOO_LARGE.value(), "fileTooLarge(max=5)", null)));
    }

    private static ByteString toByteString(DataBuffer buffer) {
        try (var input = buffer.asInputStream(true)) {
            return ByteString.readFrom(input);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** The supporting document's file, as a download; 404 if it has none. */
    @GetMapping("/{movementId}/support")
    @ResponseBodyType(byte[].class)
    public Mono<ResponseEntity<?>> downloadSupport(@PathVariable("companyId") String companyId,
            @PathVariable("movementId") String movementId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetMovementRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setMovementId(movementId).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return fileResponse("GetSupport", observer -> client.getSupport(request, authorization, observer),
            (SupportFile supportFile) -> new FileBody(supportFile.getFileName(), supportFile.getContentType(),
                supportFile.getContent().toByteArray()));
    }

    private static String requireText(RequestValidator validator, Map<String, Object> json, String field) {
        String value = validator.requiredText(json, field);
        return value == null ? "" : value;
    }

    private static String parseText(RequestValidator validator, String field, String value) {
        if (value == null) return "";
        String text = value.strip();
        if (text.length() > MAX_TEXT) validator.add(field + ": maxCharactersExceeded(max=" + MAX_TEXT + ")");
        return text;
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
