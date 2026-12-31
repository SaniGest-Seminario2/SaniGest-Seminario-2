package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.file;
import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ExportKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexRequest;
import com.sanigest.contract.catalog.v1.KardexExport;
import com.sanigest.contract.catalog.v1.RevalueStockRequest;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.gateway.dtos.KardexPageBody;
import com.sanigest.gateway.dtos.StockRevaluationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.grpc.GatewayGrpcCalls.FileBody;
import com.sanigest.gateway.mappers.InventoryRestMapper;
import com.sanigest.gateway.mappers.ProductRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.Languages;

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
 * Valued history of a product and corrections of its value. It only checks the form and forwards the Authorization header;
 * permissions and rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class KardexGatewayController {

    static final String READ_MESSAGE = "Kardex retrieved";
    static final String REVALUED_MESSAGE = "Stock revalued";
    static final String EXPORT_FILE = "kardex.csv";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final Set<String> REVALUATION_PROPERTIES = Set.of("productId", "unitCost", "reason");

    private final InventoryServiceClient client;

    public KardexGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /**
     * Page by business date, from oldest to most recent; it requires {@code INVENTORY_READ}, and comes without costs if they
     * cannot see them ({@code PRODUCTS_COST_READ}). {@code from} and {@code to} are included. {@code kind} only hides rows: the
     * balances count every movement. 404 as in the product's record. Safe to retry.
     */
    @GetMapping("/products/{productId}/kardex")
    @Returns(KardexPageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> kardex(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = filter(shape, companyId, productId, from, to, warehouseId, kind)
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetKardex", observer -> client.getKardex(request, authorization, observer), HttpStatus.OK, READ_MESSAGE,
            InventoryRestMapper::kardex);
    }

    /**
     * CSV of the whole filter, in the reader's {@code language}; it also requires {@code REPORTS_EXPORT}. 400 if it exceeds the
     * maximum number of rows. The errors arrive as {@link ApiResponse}.
     */
    @GetMapping("/products/{productId}/kardex/export")
    @Returns(byte[].class)
    public Mono<ResponseEntity<?>> export(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "language", required = false) String language) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        if (language == null || language.isBlank()) shape.add("language: required");
        var request = ExportKardexRequest.newBuilder()
            .setFilter(filter(shape, companyId, productId, from, to, warehouseId, kind))
            .setLanguage(shape.enumParam("language", language, v -> Languages.SUPPORTED.contains(v) ? v : null, "",
                String.join(", ", Languages.SUPPORTED)))
            .build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return file("ExportKardex", observer -> client.exportKardex(request, authorization, observer),
            (KardexExport r) -> new FileBody(EXPORT_FILE, "text/csv;charset=UTF-8", r.getContent().toByteArray()));
    }

    /**
     * Changes what each unit of the product's stock is worth, in all its warehouses; it requires {@code INVENTORY_MANAGE},
     * {@code PRODUCTS_COST_READ} and {@code Idempotency-Key}. 400 in {@code unitCost} if there are no units or it changes nothing.
     */
    @PostMapping("/inventory/revaluations")
    @Returns(StockRevaluationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> revalue(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, REVALUATION_PROPERTIES);
            var builder = RevalueStockRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setProductId(shape.requiredUuid(json, "productId"))
                .setUnitCost(orEmpty(shape.requiredText(json, "unitCost")))
                .setReason(orEmpty(shape.requiredText(json, "reason")));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": required");
            } else {
                builder.setIdempotencyKey(shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            var request = builder.build();
            return unary("RevalueStock", observer -> client.revalueStock(request, authorization, observer), HttpStatus.CREATED,
                REVALUED_MESSAGE, InventoryRestMapper::revaluation);
        });
    }

    private static GetKardexRequest.Builder filter(RequestShape shape, String companyId, String productId, String from,
            String to, String warehouseId, String kind) {
        return GetKardexRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setProductId(productId)
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? "" : shape.uuid("warehouseId", warehouseId.strip()))
            .setKind(shape.enumParam("kind", kind, ProductRestMapper::parseMovementKind,
                StockMovementKind.STOCK_MOVEMENT_KIND_UNSPECIFIED, ProductRestMapper.MOVEMENT_KINDS));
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
