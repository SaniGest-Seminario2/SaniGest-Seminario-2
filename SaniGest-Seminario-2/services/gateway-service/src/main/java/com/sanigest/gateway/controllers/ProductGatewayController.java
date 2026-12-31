package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetProductSummaryRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ProductCategory;
import com.sanigest.contract.catalog.v1.ProductSort;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockAdjustmentLine;
import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.ProductDetailBody;
import com.sanigest.gateway.dtos.ProductListItemBody;
import com.sanigest.gateway.dtos.ProductSummaryBody;
import com.sanigest.gateway.dtos.StockAdjustmentBody;
import com.sanigest.gateway.dtos.StockMovementBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ProductRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * A company's products and services. It neither authenticates nor authorizes: it forwards the {@code Authorization}
 * header to Catalog Service, which validates the JWT and requires each operation's permission in the company (Company
 * Service). Only the form is validated here: types, required fields, enum values and allowed properties. The service
 * validates lengths, amounts, quantities and the rules between fields.
 * <p>
 * It is not retried: after a 504 the item may have been recorded, and repeating a creation without {@code sku}
 * duplicates it. The stock adjustment can be repeated with the same {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/companies/{companyId}/products")
public class ProductGatewayController {

    static final String CREATED_MESSAGE = "Item created";
    static final String LISTED_MESSAGE = "Items retrieved";
    static final String SUMMARY_MESSAGE = "Summary retrieved";
    static final String READ_MESSAGE = "Item retrieved";
    static final String MOVEMENTS_MESSAGE = "Movements retrieved";
    static final String UPDATED_MESSAGE = "Item updated";
    static final String CHECKED_MESSAGE = "File checked";
    static final String IMPORTED_MESSAGE = "Import completed";
    static final String ADJUSTED_MESSAGE = "Stock adjusted";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_ADJUSTMENT_LINES = 200;
    static final Set<String> ADJUSTMENT_PROPERTIES = Set.of("warehouseId", "reason", "notes", "lines");
    static final Set<String> ADJUSTMENT_LINE_PROPERTIES = Set.of("productId", "lot", "expiresOn", "expectedStock", "countedStock");
    static final int MAX_QUERY_LENGTH = 100;
    static final int MAX_CODE_LENGTH = 50;
    private static final Set<String> COMMON_PROPERTIES = Set.of("type", "name", "sku", "category", "barcode", "unit",
        "description", "cost", "price", "taxRate", "taxExempt", "trackInventory", "tracking", "warrantyMonths", "minStock", "maxStock",
        "location", "mainSupplierId", "status", "availableForSale", "availableForPurchase");
    /** The initial stock is only set on creation. */
    static final Set<String> CREATE_PROPERTIES = with(with(COMMON_PROPERTIES, "initialStock"), "warehouseId");
    static final Set<String> UPDATE_PROPERTIES = with(COMMON_PROPERTIES, "version");
    static final Set<String> IMPORT_PROPERTIES = CREATE_PROPERTIES.stream()
        .filter(name -> !Set.of("mainSupplierId", "warehouseId").contains(name)).collect(Collectors.toUnmodifiableSet());

    private final ProductServiceClient client;
    private final InventoryServiceClient inventory;

    public ProductGatewayController(ProductServiceClient client, InventoryServiceClient inventory) {
        this.client = client;
        this.inventory = inventory;
    }

    /**
     * Paginated list; it requires {@code PRODUCTS_READ} (Catalog Service verifies it). {@code q} searches name, SKU
     * and category; {@code type}, {@code stockStatus} and {@code status} filter; {@code withoutCost}
     * leaves what has stock worth nothing and also requires {@code PRODUCTS_COST_READ}; {@code sort} accepts {@code name,asc}
     * (default) or {@code createdAt,desc}. Read without effects: safe to retry.
     */
    @GetMapping
    @Returns(value = ProductListItemBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "stockStatus", required = false) String stockStatus,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "withoutCost", required = false) String withoutCost,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = q == null ? "" : q.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("q: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        String exact = code == null ? "" : code.strip();
        if (exact.length() > MAX_CODE_LENGTH) {
            shape.add("code: maxCharactersExceeded(max=" + MAX_CODE_LENGTH + ")");
        }
        var request = ListProductsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setCode(exact)
            .setType(shape.enumParam("type", type, ProductRestMapper::parseType,
                ProductType.PRODUCT_TYPE_UNSPECIFIED, ProductRestMapper.TYPES))
            .setStockStatus(shape.enumParam("stockStatus", stockStatus, ProductRestMapper::parseStockStatus,
                StockStatus.STOCK_STATUS_UNSPECIFIED, ProductRestMapper.STOCK_STATUSES))
            .setStatus(shape.enumParam("status", status, ProductRestMapper::parseStatus,
                ProductStatus.PRODUCT_STATUS_UNSPECIFIED, ProductRestMapper.STATUSES))
            .setSort(shape.enumParam("sort", sort, ProductRestMapper::parseSort,
                ProductSort.PRODUCT_SORT_UNSPECIFIED, ProductRestMapper.SORTS))
            .setWithoutCost(shape.enumParam("withoutCost", withoutCost, ReceivableRestMapper::parseBoolean, Boolean.FALSE,
                ReceivableRestMapper.BOOLEANS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListProducts", observer -> client.listProducts(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ProductRestMapper::products);
    }

    /** Indicators for the whole company, without filters; it requires {@code PRODUCTS_READ}. Safe to retry. */
    @GetMapping("/summary")
    @Returns(ProductSummaryBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> summary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetProductSummaryRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetProductSummary", observer -> client.getProductSummary(request, authorization, observer),
            HttpStatus.OK, SUMMARY_MESSAGE, ProductRestMapper::summary);
    }

    /**
     * Creation; it requires {@code PRODUCTS_CREATE}. Without {@code sku} the service generates it; without
     * {@code initialStock} it starts at 0; {@code warehouseId} says where it enters and, without it, it is the default one.
     * The booleans and {@code status} are required: there are no surprising default values.
     */
    @PostMapping
    @Returns(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = createRequest(shape.companyId(companyId), json, shape);
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateProduct", observer -> client.createProduct(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, ProductRestMapper::detail);
        });
    }

    /**
     * Imports a batch (Excel read in the browser): {@code rows}, between 1 and 100 with the creation body without {@code mainSupplierId}.
     * All or nothing; it skips those that already exist, so repeating it does not duplicate. With {@code validateOnly} it only checks. It
     * requires {@code PRODUCTS_CREATE}.
     */
    @PostMapping("/import")
    @Returns(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importRows(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var request = ImportProductsRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, IMPORT_PROPERTIES,
                    (row, rowShape) -> createRequest(id, row, rowShape)))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ImportProducts", observer -> client.importProducts(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportProductsResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /**
     * Record; it requires {@code PRODUCTS_READ}. A {@code productId} that is not a UUID is 404, like any item that does
     * not exist in the company (the service decides it, after validating the user). Safe to retry.
     */
    @GetMapping("/{productId}")
    @Returns(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetProductRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setProductId(productId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetProduct", observer -> client.getProduct(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, ProductRestMapper::detail);
    }

    /**
     * Stock history, from most recent to oldest; it requires {@code INVENTORY_READ}. 404 as in the record. Safe to
     * retry.
     */
    @GetMapping("/{productId}/stock-movements")
    @Returns(value = StockMovementBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> movements(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListStockMovementsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setProductId(productId)
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListStockMovements", observer -> inventory.listStockMovements(request, authorization, observer),
            HttpStatus.OK, MOVEMENTS_MESSAGE, ProductRestMapper::movements);
    }

    /**
     * Corrects stock with what was counted: one product or a count of several. It requires {@code INVENTORY_MANAGE} and
     * {@code Idempotency-Key}. Without {@code warehouseId}, in the default warehouse. 400 in {@code lines[i].countedStock} if the stock is no longer {@code expectedStock}.
     * A product controlled by lot is counted lot by lot, with {@code lot}; {@code expiresOn} sets its expiry date.
     */
    @PostMapping("/stock-adjustments")
    @Returns(StockAdjustmentBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> adjustStock(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, ADJUSTMENT_PROPERTIES);
            var builder = AdjustStockRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setReason(shape.enumParam("reason", shape.requiredText(json, "reason"),
                    ProductRestMapper::parseAdjustmentReason, StockAdjustmentReason.STOCK_ADJUSTMENT_REASON_UNSPECIFIED,
                    ProductRestMapper.ADJUSTMENT_REASONS))
                .setNotes(shape.optionalText(json, "notes"))
                .setWarehouseId(shape.optionalUuid(json, "warehouseId"))
                .addAllLines(adjustmentLines(json, shape));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": required");
            } else {
                builder.setIdempotencyKey(shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = builder.build();
            return unary("AdjustStock", observer -> inventory.adjustStock(request, authorization, observer),
                HttpStatus.CREATED, ADJUSTED_MESSAGE, ProductRestMapper::adjustment);
        });
    }

    private static List<StockAdjustmentLine> adjustmentLines(Map<String, Object> json, RequestShape shape) {
        var result = new ArrayList<StockAdjustmentLine>();
        var lines = shape.objectList(json, "lines", MAX_ADJUSTMENT_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested("lines[" + i + "]");
            lineShape.onlyAllowed(line, ADJUSTMENT_LINE_PROPERTIES);
            result.add(StockAdjustmentLine.newBuilder()
                .setProductId(lineShape.requiredUuid(line, "productId"))
                .setLot(lineShape.optionalText(line, "lot"))
                .setExpiresOn(lineShape.optionalText(line, "expiresOn"))
                .setExpectedStock(orEmpty(lineShape.requiredText(line, "expectedStock")))
                .setCountedStock(orEmpty(lineShape.requiredText(line, "countedStock")))
                .build());
        }
        return result;
    }

    /**
     * Body: the creation one without {@code initialStock} or {@code warehouseId} and with {@code version} (required, that of the last record
     * read); it requires {@code PRODUCTS_UPDATE}. It replaces all the editable fields: an optional one that is not sent
     * becomes empty, except {@code tracking}, which stays as it is. 409 if the version is not the current one or if the SKU belongs to another item of the company.
     */
    @PutMapping("/{productId}")
    @Returns(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateProductRequest.newBuilder()
                .setProductId(productId)
                .setProduct(productRequest(shape.companyId(companyId), json, shape))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateProduct", observer -> client.updateProduct(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, ProductRestMapper::detail);
        });
    }

    private static CreateProductRequest createRequest(long companyId, Map<String, Object> json, RequestShape shape) {
        return productRequest(companyId, json, shape)
            .setInitialStock(shape.optionalText(json, "initialStock"))
            .setWarehouseId(shape.optionalText(json, "warehouseId"))
            .build();
    }

    /** Fields common to creation and editing; the form problems accumulate in {@code shape}. */
    private static CreateProductRequest.Builder productRequest(long companyId, Map<String, Object> json,
            RequestShape shape) {
        var request = CreateProductRequest.newBuilder()
            .setCompanyId(companyId)
            .setType(shape.enumParam("type", shape.requiredText(json, "type"), ProductRestMapper::parseType,
                ProductType.PRODUCT_TYPE_UNSPECIFIED, ProductRestMapper.TYPES))
            .setName(orEmpty(shape.requiredText(json, "name")))
            .setSku(shape.optionalText(json, "sku"))
            .setCategory(shape.enumParam("category", shape.optionalText(json, "category"),
                ProductRestMapper::parseCategory, ProductCategory.PRODUCT_CATEGORY_UNSPECIFIED,
                ProductRestMapper.CATEGORIES))
            .setBarcode(shape.optionalText(json, "barcode"))
            .setUnit(shape.enumParam("unit", shape.requiredText(json, "unit"), ProductRestMapper::parseUnit,
                ProductUnit.PRODUCT_UNIT_UNSPECIFIED, ProductRestMapper.UNITS))
            .setDescription(shape.optionalText(json, "description"))
            .setCost(orEmpty(shape.requiredText(json, "cost")))
            .setPrice(orEmpty(shape.requiredText(json, "price")))
            .setTaxRate(orEmpty(shape.requiredText(json, "taxRate")))
            .setTaxExempt(shape.optionalBoolean(json, "taxExempt"))
            .setTrackInventory(shape.requiredBoolean(json, "trackInventory"))
            .setTracking(shape.enumParam("tracking", shape.optionalText(json, "tracking"), ProductRestMapper::parseTracking,
                ProductTracking.PRODUCT_TRACKING_UNSPECIFIED, ProductRestMapper.TRACKINGS))
            .setMinStock(shape.optionalText(json, "minStock"))
            .setMaxStock(shape.optionalText(json, "maxStock"))
            .setLocation(shape.optionalText(json, "location"))
            .setMainSupplierId(shape.optionalText(json, "mainSupplierId"))
            .setStatus(shape.enumParam("status", shape.requiredText(json, "status"), ProductRestMapper::parseStatus,
                ProductStatus.PRODUCT_STATUS_UNSPECIFIED, ProductRestMapper.STATUSES))
            .setAvailableForSale(shape.requiredBoolean(json, "availableForSale"))
            .setAvailableForPurchase(shape.requiredBoolean(json, "availableForPurchase"));
        return json.get("warrantyMonths") == null ? request : request.setWarrantyMonths(shape.optionalInt(json, "warrantyMonths"));
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Set<String> with(Set<String> properties, String extra) {
        return Stream.concat(properties.stream(), Stream.of(extra)).collect(Collectors.toUnmodifiableSet());
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
