package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockLevelBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InventoryRestMapper;
import com.sanigest.gateway.mappers.ProductRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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

    static final String LISTED_MESSAGE = "Existencias obtenidas";
    static final String UPDATED_MESSAGE = "Existencias actualizadas correctamente";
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
    @Returns(value = StockLevelBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "productId", required = false) String productId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "stockStatus", required = false) String stockStatus,
            @RequestParam(value = "allProducts", required = false) String allProducts,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = query == null ? "" : query.strip();
        if (text.length() > RequestShape.MAX_QUERY_LENGTH) {
            shape.add("query: No debe superar " + RequestShape.MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListStockLevelsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? "" : shape.uuid("warehouseId", warehouseId.strip()))
            .setProductId(productId == null || productId.isBlank() ? "" : shape.uuid("productId", productId.strip()))
            .setQuery(text)
            .setStockStatus(shape.enumParam("stockStatus", stockStatus, ProductRestMapper::parseStockStatus,
                StockStatus.STOCK_STATUS_UNSPECIFIED, ProductRestMapper.STOCK_STATUSES))
            .setAllProducts(shape.enumParam("allProducts", allProducts, ReceivableRestMapper::parseBoolean,
                Boolean.FALSE, ReceivableRestMapper.BOOLEANS))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListStockLevels", observer -> client.listStockLevels(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::levels);
    }

    /**
     * Minimum, maximum and location of a product in a warehouse; it requires {@code INVENTORY_MANAGE}. The stock is only
     * changed with an adjustment. {@code version} is 0 if the product has never been in it; 409 if it is not the current one.
     */
    @PutMapping("/{productId}/{warehouseId}")
    @Returns(StockLevelBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @PathVariable("warehouseId") String warehouseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateStockLevelRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setProductId(productId)
                .setWarehouseId(warehouseId)
                .setMinStock(orEmpty(shape.requiredText(json, "minStock")))
                .setMaxStock(shape.optionalText(json, "maxStock"))
                .setLocation(shape.optionalText(json, "location"))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateStockLevel", observer -> client.updateStockLevel(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InventoryRestMapper::level);
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
