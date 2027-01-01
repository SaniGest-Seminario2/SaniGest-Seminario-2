package com.sanigest.gateway.controllers.inventory;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.ListStockLotsRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockLotBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.inventory.InventoryRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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

/** Lots of the products controlled by lot. It only checks the form; permissions and rules are verified by Catalog Service. */
@RestController
@RequestMapping("/companies/{companyId}/inventory/lots")
public class StockLotGatewayController {

    static final String LISTED_MESSAGE = "Lots retrieved";

    private final InventoryServiceClient client;

    public StockLotGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /**
     * Page of the lots with units, by expiry date and at the end those that do not expire; it requires {@code INVENTORY_READ}.
     * {@code query} searches the lot, and the name, SKU and barcode of its product; {@code expiresUntil} ({@code YYYY-MM-DD}) leaves
     * those that expire on that day or before, also the already expired. Safe to retry.
     */
    @GetMapping
    @ResponseBodyType(value = StockLotBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "warehouseId", required = false) String warehouseId,
            @RequestParam(value = "productId", required = false) String productId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "expiresUntil", required = false) String expiresUntil,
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
        var request = ListStockLotsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setWarehouseId(warehouseId == null || warehouseId.isBlank() ? ""
                : validator.requireUuid("warehouseId", warehouseId.strip()))
            .setProductId(productId == null || productId.isBlank() ? ""
                : validator.requireUuid("productId", productId.strip()))
            .setQuery(text)
            .setExpiresUntil(expiresUntil == null ? "" : expiresUntil.strip())
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListStockLots", observer -> client.listStockLots(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::toLots);
    }
}
