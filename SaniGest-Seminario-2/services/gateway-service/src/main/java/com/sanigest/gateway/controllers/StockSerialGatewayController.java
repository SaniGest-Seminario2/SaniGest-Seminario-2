package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ListStockSerialsRequest;
import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockSerialBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InventoryRestMapper;
import com.sanigest.gateway.mappers.ProductRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/** Serial numbers. It only checks the form; permissions and rules are verified by Catalog Service. */
@RestController
@RequestMapping("/companies/{companyId}/inventory/serials")
public class StockSerialGatewayController {

    static final String LISTED_MESSAGE = "Serial numbers retrieved";

    private final InventoryServiceClient client;

    public StockSerialGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /**
     * Page of the serial numbers, also those no longer in stock, by product; it requires {@code INVENTORY_READ}. {@code query}
     * searches the serial, and the name, SKU and barcode of its product. Safe to retry.
     */
    @GetMapping
    @Returns(value = StockSerialBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "productId", required = false) String productId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = query == null ? "" : query.strip();
        if (text.length() > RequestShape.MAX_QUERY_LENGTH) {
            shape.add("query: maxCharactersExceeded(max=" + RequestShape.MAX_QUERY_LENGTH + ")");
        }
        var request = ListStockSerialsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? "" : shape.uuid("warehouseId", warehouseId.strip()))
            .setProductId(productId == null || productId.isBlank() ? "" : shape.uuid("productId", productId.strip()))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, ProductRestMapper::parseSerialStatus,
                SerialStatus.SERIAL_STATUS_UNSPECIFIED, ProductRestMapper.SERIAL_STATUSES))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListStockSerials", observer -> client.listStockSerials(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::serials);
    }
}
