package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;
import static com.sanigest.gateway.utils.RequestShape.IDEMPOTENCY_KEY;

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
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockTransferBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.StockTransferRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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
    @Returns(value = StockTransferBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = ListStockTransfersRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setStatus(shape.enumParam("status", status, StockTransferRestMapper::parseStatus,
                StockTransferStatus.STOCK_TRANSFER_STATUS_UNSPECIFIED, StockTransferRestMapper.STATUSES))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListStockTransfers", observer -> client.listStockTransfers(request, authorization, observer), HttpStatus.OK,
            LISTED_MESSAGE, StockTransferRestMapper::page);
    }

    /** With its lines; it requires {@code INVENTORY_READ}. Safe to retry. */
    @GetMapping("/{transferId}")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetStockTransferRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setTransferId(transferId).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetStockTransfer", observer -> client.getStockTransfer(request, authorization, observer), HttpStatus.OK,
            FOUND_MESSAGE, StockTransferRestMapper::transfer);
    }

    /** A draft, which does not touch the stock; it requires {@code INVENTORY_MANAGE} and {@code Idempotency-Key}, like the rest. */
    @PostMapping
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, CREATE_PROPERTIES, (json, shape) -> {
            var request = CreateStockTransferRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setIdempotencyKey(key(shape, idempotencyKey)).setDraft(draft(json, shape)).build();
            return () -> unary("CreateStockTransfer", observer -> client.createStockTransfer(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Replaces all the fields of a draft; it requires {@code INVENTORY_MANAGE}. 409 if the version is not the current one. */
    @PutMapping("/{transferId}")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, UPDATE_PROPERTIES, (json, shape) -> {
            var request = UpdateStockTransferRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setTransferId(transferId)
                .setVersion(shape.requiredLong(json, "version")).setDraft(draft(json, shape)).build();
            return () -> unary("UpdateStockTransfer", observer -> client.updateStockTransfer(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Takes the goods out of the source. 400 in {@code lines[i].quantity} if they are not available there; in
     * {@code lines[i].lot} if the chosen lot expired. */
    @PostMapping("/{transferId}/send")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> send(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version"), (json, shape) -> {
            var request = action(companyId, transferId, idempotencyKey, json, shape);
            return () -> unary("SendStockTransfer", observer -> client.sendStockTransfer(request, authorization, observer),
                HttpStatus.OK, SENT_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Puts in the destination what arrived now ({@code lines}). When everything has arrived, the transfer is finished. */
    @PostMapping("/{transferId}/receive")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> receive(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version", "lines"), (json, shape) -> {
            var request = ReceiveStockTransferRequest.newBuilder()
                .setAction(action(companyId, transferId, idempotencyKey, json, shape)).addAllLines(lines(json, shape, ARRIVED_LINE_PROPERTIES)).build();
            return () -> unary("ReceiveStockTransfer", observer -> client.receiveStockTransfer(request, authorization, observer),
                HttpStatus.OK, RECEIVED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Finishes it with something missing, which leaves the stock with an adjustment. It requires a {@code reason}. */
    @PostMapping("/{transferId}/close")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> close(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version", "reason"), (json, shape) -> {
            var request = CloseStockTransferRequest.newBuilder()
                .setAction(action(companyId, transferId, idempotencyKey, json, shape))
                .setReason(orEmpty(shape.requiredText(json, "reason"))).build();
            return () -> unary("CloseStockTransfer", observer -> client.closeStockTransfer(request, authorization, observer),
                HttpStatus.OK, CLOSED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    /** Only a draft: one already sent is received or closed. */
    @PostMapping("/{transferId}/cancel")
    @Returns(StockTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> cancel(@PathVariable("companyId") String companyId,
            @PathVariable("transferId") String transferId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        return write(authorization, body, Set.of("version"), (json, shape) -> {
            var request = action(companyId, transferId, idempotencyKey, json, shape);
            return () -> unary("CancelStockTransfer", observer -> client.cancelStockTransfer(request, authorization, observer),
                HttpStatus.OK, CANCELLED_MESSAGE, StockTransferRestMapper::transfer);
        });
    }

    private interface Call {
        Mono<ResponseEntity<ApiResponse<?>>> run();
    }

    /** Builds the request, and only calls if its form is right. */
    private static Mono<ResponseEntity<ApiResponse<?>>> write(String authorization, Mono<Map<String, Object>> body,
            Set<String> properties, BiFunction<Map<String, Object>, RequestShape, Call> request) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, properties);
            var call = request.apply(json, shape);
            return shape.hasProblems() ? Mono.just(shape.badRequest()) : call.run();
        });
    }

    private static StockTransferActionRequest action(String companyId, String transferId, String idempotencyKey,
            Map<String, Object> json, RequestShape shape) {
        return StockTransferActionRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setTransferId(transferId)
            .setIdempotencyKey(key(shape, idempotencyKey)).setVersion(shape.requiredLong(json, "version")).build();
    }

    private static String key(RequestShape shape, String value) {
        if (value == null || value.isBlank()) {
            shape.add(IDEMPOTENCY_KEY + ": required");
            return "";
        }
        return shape.uuid(IDEMPOTENCY_KEY, value.strip());
    }

    private static StockTransferDraft draft(Map<String, Object> json, RequestShape shape) {
        return StockTransferDraft.newBuilder().setFromWarehouseId(shape.requiredUuid(json, "fromWarehouseId"))
            .setToWarehouseId(shape.requiredUuid(json, "toWarehouseId")).setNotes(shape.optionalText(json, "notes"))
            .addAllLines(lines(json, shape, DRAFT_LINE_PROPERTIES)).build();
    }

    private static List<StockTransferQuantity> lines(Map<String, Object> json, RequestShape shape, Set<String> properties) {
        var result = new ArrayList<StockTransferQuantity>();
        var lines = shape.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested("lines[" + i + "]");
            lineShape.onlyAllowed(line, properties);
            result.add(StockTransferQuantity.newBuilder().setProductId(lineShape.requiredUuid(line, "productId"))
                .setQuantity(orEmpty(lineShape.requiredText(line, "quantity"))).setLot(lineShape.optionalText(line, "lot"))
                .addAllSerials(lineShape.serials(line)).build());
        }
        return result;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
