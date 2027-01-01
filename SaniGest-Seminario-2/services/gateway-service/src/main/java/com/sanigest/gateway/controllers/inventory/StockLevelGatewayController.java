package com.sanigest.gateway.controllers.inventory;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockLevelBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.mappers.inventory.InventoryRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Stock of each product in each warehouse. It only checks the form and forwards the Authorization header; permissions and
 * rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}/inventory/levels")
public class StockLevelGatewayController {

    static final String LISTED_MESSAGE = "Stock retrieved";
    static final String UPDATED_MESSAGE = "Stock limits updated";
    static final Set<String> UPDATE_PROPERTIES = Set.of("minStock", "maxStock", "location", "version");

    private final InventoryServiceClient client;

    public StockLevelGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /**
     * Page by product name, only of products that track stock; it requires {@code INVENTORY_READ}. {@code query} searches
     * name, SKU and barcode; {@code productId} leaves one row per warehouse; {@code allProducts} adds, with 0,
     * those that have never been in an active warehouse; {@code stockStatus} compares with the minimum of each warehouse. Safe to retry.
     */
    @GetMapping
    @ResponseBodyType(value = StockLevelBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "productId", required = false) String productId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "stockStatus", required = false) String stockStatus,
            @RequestParam(value = "allProducts", required = false) String allProducts,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = query == null ? "" : query.strip();
        if (text.length() > RequestValidator.MAX_QUERY_LENGTH) {
            validator.add("query: maxCharactersExceeded(max=" + RequestValidator.MAX_QUERY_LENGTH + ")");
        }
        var request = ListStockLevelsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? ""
                : validator.requireUuid("warehouseId", warehouseId.strip()))
            .setProductId(productId == null || productId.isBlank() ? ""
                : validator.requireUuid("productId", productId.strip()))
            .setQuery(text)
            .setStockStatus(validator.enumParam("stockStatus", stockStatus, ProductRestMapper::parseStockStatus,
                StockStatus.STOCK_STATUS_UNSPECIFIED, ProductRestMapper.STOCK_STATUSES))
            .setAllProducts(validator.enumParam("allProducts", allProducts, ReceivableRestMapper::parseBoolean,
                Boolean.FALSE, ReceivableRestMapper.BOOLEANS))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListStockLevels", observer -> client.listStockLevels(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::toLevels);
    }

    /**
     * Minimum, maximum and location of a product in a warehouse; it requires {@code INVENTORY_MANAGE}. The stock is only
     * changed with an adjustment. {@code version} is 0 if the product has never been in it; 409 if it is not the current one.
     */
    @PutMapping("/{productId}/{warehouseId}")
    @ResponseBodyType(StockLevelBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @PathVariable("warehouseId") String warehouseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateStockLevelRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setProductId(productId)
                .setWarehouseId(warehouseId)
                .setMinStock(orEmpty(validator.requiredText(json, "minStock")))
                .setMaxStock(validator.optionalText(json, "maxStock"))
                .setLocation(validator.optionalText(json, "location"))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateStockLevel", observer -> client.updateStockLevel(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InventoryRestMapper::toLevel);
        });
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
