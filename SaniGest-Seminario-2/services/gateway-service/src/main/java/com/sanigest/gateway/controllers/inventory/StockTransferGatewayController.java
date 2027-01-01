package com.sanigest.gateway.controllers.inventory;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;
import static com.sanigest.gateway.utils.validator.RequestValidator.IDEMPOTENCY_KEY;

import com.sanigest.contract.catalog.v1.CloseStockTransferRequest;
import com.sanigest.contract.catalog.v1.CreateStockTransferRequest;
import com.sanigest.contract.catalog.v1.GetStockTransferRequest;
import com.sanigest.contract.catalog.v1.ListStockTransfersRequest;
import com.sanigest.contract.catalog.v1.ReceiveStockTransferRequest;
import com.sanigest.contract.catalog.v1.StockTransferActionRequest;
import com.sanigest.contract.catalog.v1.StockTransferDraft;
import com.sanigest.contract.catalog.v1.StockTransferQuantity;
import com.sanigest.contract.catalog.v1.StockTransferStatus;
import com.sanigest.contract.catalog.v1.UpdateStockTransferRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockTransferBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.inventory.StockTransferRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * Transfers between a company's warehouses. It only checks the form and forwards the Authorization header; permissions and
 * rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}/inventory/transfers")
public class StockTransferGatewayController {

    static final String LISTED_MESSAGE = "Transfers retrieved";
    static final String FOUND_MESSAGE = "Transfer retrieved";
    static final String CREATED_MESSAGE = "Transfer created";
    static final String UPDATED_MESSAGE = "Transfer updated";
    static final String SENT_MESSAGE = "Transfer sent";
    static final String RECEIVED_MESSAGE = "Reception recorded";
    static final String CLOSED_MESSAGE = "Transfer closed";
    static final String CANCELLED_MESSAGE = "Transfer cancelled";

    private static final int MAX_LINES = 200;
    private static final Set<String> CREATE_PROPERTIES = Set.of("fromWarehouseId", "toWarehouseId", "notes", "lines");
    private static final Set<String> UPDATE_PROPERTIES = Set.of("fromWarehouseId", "toWarehouseId", "notes", "lines", "version");
    private static final Set<String> DRAFT_LINE_PROPERTIES = Set.of("productId", "quantity", "lot", "serials");
    private static final Set<String> ARRIVED_LINE_PROPERTIES = Set.of("productId", "quantity", "serials");

    private final InventoryServiceClient client;

    public StockTransferGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /** From most recent to oldest, without their lines; it requires {@code INVENTORY_READ}. Safe to retry. */
    @GetMapping
    @ResponseBodyType(value = StockTransferBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = ListStockTransfersRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setStatus(validator.enumParam("status", status, StockTransferRestMapper::parseStatus,
                StockTransferStatus.STOCK_TRANSFER_STATUS_UNSPECIFIED, StockTransferRestMapper.STATUSES))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0)).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ListStockTransfers", observer -> client.listStockTransfers(request, authorization, observer), HttpStatus.OK,
            LISTED_MESSAGE, StockTransferRestMapper::toPage);
    }

    /** With its lines; it requires {@code INVENTORY_READ}. Safe to retry. */
    @GetMapping("/{transferId}")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = GetStockTransferRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setTransferId(transferId).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetStockTransfer", observer -> client.getStockTransfer(request, authorization, observer), HttpStatus.OK,
            FOUND_MESSAGE, StockTransferRestMapper::transfer);
    }

    /** A draft, which does not touch the stock; it requires {@code INVENTORY_MANAGE} and {@code Idempotency-Key}, like the rest. */
    @PostMapping
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, CREATE_PROPERTIES, (json, validator) -> {
            var request = CreateStockTransferRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setIdempotencyKey(requireIdempotencyKey(validator, idempotencyKey))
                .setDraft(parseDraft(json, validator)).build();
            return () -> unary("CreateStockTransfer", observer -> client.createStockTransfer(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Replaces all the fields of a draft; it requires {@code INVENTORY_MANAGE}. 409 if the version is not the current one. */
    @PutMapping("/{transferId}")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, UPDATE_PROPERTIES, (json, validator) -> {
            var request = UpdateStockTransferRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setTransferId(transferId)
                .setVersion(validator.requiredLong(json, "version")).setDraft(parseDraft(json, validator)).build();
            return () -> unary("UpdateStockTransfer", observer -> client.updateStockTransfer(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Takes the goods out of the source. 400 in {@code lines[i].quantity} if they are not available there; in
     * {@code lines[i].lot} if the chosen lot expired. */
    @PostMapping("/{transferId}/send")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> send(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version"), (json, validator) -> {
            var request = toActionRequest(companyId, transferId, idempotencyKey, json, validator);
            return () -> unary("SendStockTransfer", observer -> client.sendStockTransfer(request, authorization, observer),
                HttpStatus.OK, SENT_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Puts in the destination what arrived now ({@code lines}). When everything has arrived, the transfer is finished. */
    @PostMapping("/{transferId}/receive")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> receive(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version", "lines"), (json, validator) -> {
            var request = ReceiveStockTransferRequest.newBuilder()
                .setAction(toActionRequest(companyId, transferId, idempotencyKey, json, validator))
                .addAllLines(parseLines(json, validator, ARRIVED_LINE_PROPERTIES)).build();
            return () -> unary("ReceiveStockTransfer", observer -> client.receiveStockTransfer(request, authorization, observer),
                HttpStatus.OK, RECEIVED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Finishes it with something missing, which leaves the stock with an adjustment. It requires a {@code reason}. */
    @PostMapping("/{transferId}/close")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> close(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version", "reason"), (json, validator) -> {
            var request = CloseStockTransferRequest.newBuilder()
                .setAction(toActionRequest(companyId, transferId, idempotencyKey, json, validator))
                .setReason(orEmpty(validator.requiredText(json, "reason"))).build();
            return () -> unary("CloseStockTransfer", observer -> client.closeStockTransfer(request, authorization, observer),
                HttpStatus.OK, CLOSED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Only a draft: one already sent is received or closed. */
    @PostMapping("/{transferId}/cancel")
    @ResponseBodyType(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> cancel(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version"), (json, validator) -> {
            var request = toActionRequest(companyId, transferId, idempotencyKey, json, validator);
            return () -> unary("CancelStockTransfer", observer -> client.cancelStockTransfer(request, authorization, observer),
                HttpStatus.OK, CANCELLED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    private interface Call {
        Mono<ResponseEntity<ApiResponse<?>>> run();
    }

    /** Builds the request, and only calls if its form is right. */
    private static Mono<ResponseEntity<ApiResponse<?>>> write(String authorization, Mono<Map<String, Object>> body,
            Set<String> properties, BiFunction<Map<String, Object>, RequestValidator, Call> request) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, properties);
            var call = request.apply(json, validator);
            return validator.hasProblems() ? Mono.just(validator.badRequest()) : call.run();
        });
    }

    private static StockTransferActionRequest toActionRequest(String companyId, String transferId,
        String idempotencyKey,
            Map<String, Object> json, RequestValidator validator) {
        return StockTransferActionRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setTransferId(transferId)
            .setIdempotencyKey(requireIdempotencyKey(validator, idempotencyKey))
            .setVersion(validator.requiredLong(json, "version")).build();
    }

    private static String requireIdempotencyKey(RequestValidator validator, String value) {
        if (value == null || value.isBlank()) {
            validator.add(IDEMPOTENCY_KEY + ": required");
            return "";
        }
        return validator.requireUuid(IDEMPOTENCY_KEY, value.strip());
    }

    private static StockTransferDraft parseDraft(Map<String, Object> json, RequestValidator validator) {
        return StockTransferDraft.newBuilder().setFromWarehouseId(validator.requiredUuid(json, "fromWarehouseId"))
            .setToWarehouseId(validator.requiredUuid(json, "toWarehouseId"))
            .setNotes(validator.optionalText(json, "notes"))
            .addAllLines(parseLines(json, validator, DRAFT_LINE_PROPERTIES)).build();
    }

    private static List<StockTransferQuantity> parseLines(Map<String, Object> json, RequestValidator validator,
        Set<String> properties) {
        var result = new ArrayList<StockTransferQuantity>();
        var lines = validator.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineValidator = validator.atPath("lines[" + i + "]");
            lineValidator.onlyAllowed(line, properties);
            result.add(StockTransferQuantity.newBuilder().setProductId(lineValidator.requiredUuid(line, "productId"))
                .setQuantity(orEmpty(lineValidator.requiredText(line, "quantity")))
                .setLot(lineValidator.optionalText(line, "lot"))
                .addAllSerials(lineValidator.parseSerials(line)).build());
        }
        return result;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
