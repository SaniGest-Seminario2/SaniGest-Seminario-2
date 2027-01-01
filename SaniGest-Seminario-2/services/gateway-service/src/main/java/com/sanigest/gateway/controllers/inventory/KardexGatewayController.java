package com.sanigest.gateway.controllers.inventory;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.fileResponse;
import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ExportKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexRequest;
import com.sanigest.contract.catalog.v1.KardexExport;
import com.sanigest.contract.catalog.v1.RevalueStockRequest;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.gateway.dtos.inventory.KardexPageBody;
import com.sanigest.gateway.dtos.inventory.StockRevaluationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.grpc.GatewayGrpcCalls.FileBody;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.mappers.inventory.InventoryRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.utils.text.Languages;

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
    @ResponseBodyType(KardexPageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getKardex(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = filter(validator, companyId, productId, from, to, warehouseId, kind)
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetKardex", observer -> client.getKardex(request, authorization, observer), HttpStatus.OK, READ_MESSAGE,
            InventoryRestMapper::toKardex);
    }

    /**
     * CSV of the whole filter, in the reader's {@code language}; it also requires {@code REPORTS_EXPORT}. 400 if it exceeds the
     * maximum number of rows. The errors arrive as {@link ApiResponse}.
     */
    @GetMapping("/products/{productId}/kardex/export")
    @ResponseBodyType(byte[].class)
    public Mono<ResponseEntity<?>> export(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "language", required = false) String language) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        if (language == null || language.isBlank()) validator.add("language: required");
        var request = ExportKardexRequest.newBuilder()
            .setFilter(filter(validator, companyId, productId, from, to, warehouseId, kind))
            .setLanguage(validator.enumParam("language", language,
                candidate -> Languages.SUPPORTED.contains(candidate) ? candidate : null, "",
                String.join(", ", Languages.SUPPORTED)))
            .build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return fileResponse("ExportKardex", observer -> client.exportKardex(request, authorization, observer),
            (KardexExport kardexExport) -> new FileBody(EXPORT_FILE, "text/csv;charset=UTF-8",
                kardexExport.getContent().toByteArray()));
    }

    /**
     * Changes what each unit of the product's stock is worth, in all its warehouses; it requires {@code INVENTORY_MANAGE},
     * {@code PRODUCTS_COST_READ} and {@code Idempotency-Key}. 400 in {@code unitCost} if there are no units or it changes nothing.
     */
    @PostMapping("/inventory/revaluations")
    @ResponseBodyType(StockRevaluationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> revalue(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, REVALUATION_PROPERTIES);
            var builder = RevalueStockRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setProductId(validator.requiredUuid(json, "productId"))
                .setUnitCost(orEmpty(validator.requiredText(json, "unitCost")))
                .setReason(orEmpty(validator.requiredText(json, "reason")));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(IDEMPOTENCY_KEY + ": required");
            } else {
                builder.setIdempotencyKey(validator.requireUuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = builder.build();
            return unary("RevalueStock", observer -> client.revalueStock(request, authorization, observer), HttpStatus.CREATED,
                REVALUED_MESSAGE, InventoryRestMapper::toRevaluation);
        });
    }

    private static GetKardexRequest.Builder filter(RequestValidator validator, String companyId, String productId,
        String from,
            String to, String warehouseId, String kind) {
        return GetKardexRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setProductId(productId)
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? ""
                : validator.requireUuid("warehouseId", warehouseId.strip()))
            .setKind(validator.enumParam("kind", kind, ProductRestMapper::parseMovementKind,
                StockMovementKind.STOCK_MOVEMENT_KIND_UNSPECIFIED, ProductRestMapper.MOVEMENT_KINDS));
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
