package com.sanigest.gateway.controllers.catalog;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetProductSummaryRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ProductSort;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.ProductVariantFilter;
import com.sanigest.contract.catalog.v1.StockAdjustmentLine;
import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.catalog.ProductDetailBody;
import com.sanigest.gateway.dtos.catalog.ProductListItemBody;
import com.sanigest.gateway.dtos.catalog.ProductSummaryBody;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockAdjustmentBody;
import com.sanigest.gateway.dtos.inventory.StockMovementBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
    private static final Set<String> COMMON_PROPERTIES = Set.of("type", "name", "sku", "categoryId", "brandId", "barcode", "unit",
        "description", "cost", "price", "taxRate", "taxExempt", "trackInventory", "tracking", "warrantyMonths", "minStock", "maxStock",
        "location", "mainSupplierId", "status", "availableForSale", "availableForPurchase", "units");
    private static final Set<String> UNIT_PROPERTIES = Set.of("unit", "factor", "barcode", "forPurchase", "forSale");
    /** More than there are: the service says which one is repeated. */
    private static final int MAX_UNITS = 12;
    /** The initial stock is only set on creation. */
    static final Set<String> CREATE_PROPERTIES = with(with(COMMON_PROPERTIES, "initialStock"), "warehouseId");
    static final Set<String> UPDATE_PROPERTIES = with(COMMON_PROPERTIES, "version");
    static final Set<String> IMPORT_PROPERTIES = CREATE_PROPERTIES.stream()
        .filter(name -> !Set.of("mainSupplierId", "warehouseId", "units").contains(name)).collect(Collectors.toUnmodifiableSet());

    private final ProductServiceClient client;
    private final InventoryServiceClient inventory;

    public ProductGatewayController(ProductServiceClient client, InventoryServiceClient inventory) {
        this.client = client;
        this.inventory = inventory;
    }

    /**
     * Paginated list; it requires {@code PRODUCTS_READ} (Catalog Service verifies it). {@code q} searches name, SKU
     * and category; {@code type}, {@code stockStatus} and {@code status} filter; {@code withoutCost}
     * leaves what has stock worth nothing and also requires {@code PRODUCTS_COST_READ}; {@code parentId} leaves the variants of an
     * item; {@code variants=SELLABLE} leaves out their parents, which cannot be sold, bought or stocked, and {@code GROUPED} shows only the
     * parent, unless the search matches just the variant, like its SKU; {@code sort} accepts {@code name,asc}
     * (default) or {@code createdAt,desc}. Read without effects: safe to retry.
     */
    @GetMapping
    @ResponseBodyType(value = ProductListItemBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String searchText,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "stockStatus", required = false) String stockStatus,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "withoutCost", required = false) String withoutCost,
            @RequestParam(value = "parentId", required = false) String parentId,
            @RequestParam(value = "variants", required = false) String variants,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = searchText == null ? "" : searchText.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("q: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        String exact = code == null ? "" : code.strip();
        if (exact.length() > MAX_CODE_LENGTH) {
            validator.add("code: maxCharactersExceeded(max=" + MAX_CODE_LENGTH + ")");
        }
        var request = ListProductsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setCode(exact)
            .setType(validator.enumParam("type", type, ProductRestMapper::parseType,
                ProductType.PRODUCT_TYPE_UNSPECIFIED, ProductRestMapper.TYPES))
            .setStockStatus(validator.enumParam("stockStatus", stockStatus, ProductRestMapper::parseStockStatus,
                StockStatus.STOCK_STATUS_UNSPECIFIED, ProductRestMapper.STOCK_STATUSES))
            .setStatus(validator.enumParam("status", status, ProductRestMapper::parseStatus,
                ProductStatus.PRODUCT_STATUS_UNSPECIFIED, ProductRestMapper.STATUSES))
            .setSort(validator.enumParam("sort", sort, ProductRestMapper::parseSort,
                ProductSort.PRODUCT_SORT_UNSPECIFIED, ProductRestMapper.SORTS))
            .setWithoutCost(validator.enumParam("withoutCost", withoutCost, ReceivableRestMapper::parseBoolean,
                Boolean.FALSE,
                ReceivableRestMapper.BOOLEANS))
            .setParentId(parentId == null ? "" : parentId.strip())
            .setVariants(validator.enumParam("variants", variants, ProductRestMapper::parseVariantFilter,
                ProductVariantFilter.PRODUCT_VARIANT_FILTER_UNSPECIFIED, ProductRestMapper.VARIANT_FILTERS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListProducts", observer -> client.listProducts(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ProductRestMapper::toProducts);
    }

    /** Indicators for the whole company, without filters; it requires {@code PRODUCTS_READ}. Safe to retry. */
    @GetMapping("/summary")
    @ResponseBodyType(ProductSummaryBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getSummary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetProductSummaryRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetProductSummary", observer -> client.getProductSummary(request, authorization, observer),
            HttpStatus.OK, SUMMARY_MESSAGE, ProductRestMapper::toSummary);
    }

    /**
     * Creation; it requires {@code PRODUCTS_CREATE}. Without {@code sku} the service generates it; without
     * {@code initialStock} it starts at 0; {@code warehouseId} says where it enters and, without it, it is the default one.
     * The booleans and {@code status} are required: there are no surprising default values.
     */
    @PostMapping
    @ResponseBodyType(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = createRequest(validator.companyId(companyId), json, validator);
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateProduct", observer -> client.createProduct(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, ProductRestMapper::toDetail);
        });
    }

    /**
     * Imports a batch (Excel read in the browser): {@code rows}, between 1 and 100 with the creation body without {@code mainSupplierId}.
     * All or nothing; it skips those that already exist, so repeating it does not duplicate. With {@code validateOnly} it only checks. It
     * requires {@code PRODUCTS_CREATE}.
     */
    @PostMapping("/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importRows(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            var request = ImportProductsRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, IMPORT_PROPERTIES,
                    (row, rowValidator) -> createRequest(id, row, rowValidator)))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportProducts", observer -> client.importProducts(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportProductsResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /**
     * Record; it requires {@code PRODUCTS_READ}. A {@code productId} that is not a UUID is 404, like any item that does
     * not exist in the company (the service decides it, after validating the user). Safe to retry.
     */
    @GetMapping("/{productId}")
    @ResponseBodyType(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetProductRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setProductId(productId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetProduct", observer -> client.getProduct(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, ProductRestMapper::toDetail);
    }

    /**
     * Stock history, from most recent to oldest; it requires {@code INVENTORY_READ}. 404 as in the record. Safe to
     * retry.
     */
    @GetMapping("/{productId}/stock-movements")
    @ResponseBodyType(value = StockMovementBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> listMovements(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListStockMovementsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setProductId(productId)
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListStockMovements", observer -> inventory.listStockMovements(request, authorization, observer),
            HttpStatus.OK, MOVEMENTS_MESSAGE, ProductRestMapper::toMovements);
    }

    /**
     * Corrects stock with what was counted: one product or a count of several. It requires {@code INVENTORY_MANAGE} and
     * {@code Idempotency-Key}. Without {@code warehouseId}, in the default warehouse. 400 in {@code lines[i].countedStock} if the stock is no longer {@code expectedStock}.
     * A product controlled by lot is counted lot by lot, with {@code lot}; {@code expiresOn} sets its expiry date.
     */
    @PostMapping("/stock-adjustments")
    @ResponseBodyType(StockAdjustmentBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> adjustStock(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, ADJUSTMENT_PROPERTIES);
            var builder = AdjustStockRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setReason(validator.enumParam("reason", validator.requiredText(json, "reason"),
                    ProductRestMapper::parseAdjustmentReason, StockAdjustmentReason.STOCK_ADJUSTMENT_REASON_UNSPECIFIED,
                    ProductRestMapper.ADJUSTMENT_REASONS))
                .setNotes(validator.optionalText(json, "notes"))
                .setWarehouseId(validator.optionalUuid(json, "warehouseId"))
                .addAllLines(adjustmentLines(json, validator));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(IDEMPOTENCY_KEY + ": required");
            } else {
                builder.setIdempotencyKey(validator.requireUuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            var request = builder.build();
            return unary("AdjustStock", observer -> inventory.adjustStock(request, authorization, observer),
                HttpStatus.CREATED, ADJUSTED_MESSAGE, ProductRestMapper::toAdjustment);
        });
    }

    private static List<StockAdjustmentLine> adjustmentLines(Map<String, Object> json, RequestValidator validator) {
        var result = new ArrayList<StockAdjustmentLine>();
        var lines = validator.objectList(json, "lines", MAX_ADJUSTMENT_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineValidator = validator.atPath("lines[" + i + "]");
            lineValidator.onlyAllowed(line, ADJUSTMENT_LINE_PROPERTIES);
            result.add(StockAdjustmentLine.newBuilder()
                .setProductId(lineValidator.requiredUuid(line, "productId"))
                .setLot(lineValidator.optionalText(line, "lot"))
                .setExpiresOn(lineValidator.optionalText(line, "expiresOn"))
                .setExpectedStock(orEmpty(lineValidator.requiredText(line, "expectedStock")))
                .setCountedStock(orEmpty(lineValidator.requiredText(line, "countedStock")))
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
    @ResponseBodyType(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateProductRequest.newBuilder()
                .setProductId(productId)
                .setProduct(productRequest(validator.companyId(companyId), json, validator))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateProduct", observer -> client.updateProduct(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, ProductRestMapper::toDetail);
        });
    }

    private static CreateProductRequest createRequest(long companyId, Map<String, Object> json,
        RequestValidator validator) {
        return productRequest(companyId, json, validator)
            .setInitialStock(validator.optionalText(json, "initialStock"))
            .setWarehouseId(validator.optionalText(json, "warehouseId"))
            .build();
    }

    /** Fields common to creation and editing; the form problems accumulate in {@code validator}. */
    private static CreateProductRequest.Builder productRequest(long companyId, Map<String, Object> json,
            RequestValidator validator) {
        var request = CreateProductRequest.newBuilder()
            .setCompanyId(companyId)
            .setType(validator.enumParam("type", validator.requiredText(json, "type"), ProductRestMapper::parseType,
                ProductType.PRODUCT_TYPE_UNSPECIFIED, ProductRestMapper.TYPES))
            .setName(orEmpty(validator.requiredText(json, "name")))
            .setSku(validator.optionalText(json, "sku"))
            .setCategoryId(validator.optionalText(json, "categoryId"))
            .setBrandId(validator.optionalText(json, "brandId"))
            .setBarcode(validator.optionalText(json, "barcode"))
            .setUnit(validator.enumParam("unit", validator.requiredText(json, "unit"), ProductRestMapper::parseUnit,
                ProductUnit.PRODUCT_UNIT_UNSPECIFIED, ProductRestMapper.UNITS))
            .setDescription(validator.optionalText(json, "description"))
            .setCost(orEmpty(validator.requiredText(json, "cost")))
            .setPrice(orEmpty(validator.requiredText(json, "price")))
            .setTaxRate(orEmpty(validator.requiredText(json, "taxRate")))
            .setTaxExempt(validator.optionalBoolean(json, "taxExempt"))
            .setTrackInventory(validator.requiredBoolean(json, "trackInventory"))
            .setTracking(validator.enumParam("tracking", validator.optionalText(json, "tracking"),
                ProductRestMapper::parseTracking,
                ProductTracking.PRODUCT_TRACKING_UNSPECIFIED, ProductRestMapper.TRACKINGS))
            .setMinStock(validator.optionalText(json, "minStock"))
            .setMaxStock(validator.optionalText(json, "maxStock"))
            .setLocation(validator.optionalText(json, "location"))
            .setMainSupplierId(validator.optionalText(json, "mainSupplierId"))
            .setStatus(validator.enumParam("status", validator.requiredText(json, "status"),
                ProductRestMapper::parseStatus,
                ProductStatus.PRODUCT_STATUS_UNSPECIFIED, ProductRestMapper.STATUSES))
            .setAvailableForSale(validator.requiredBoolean(json, "availableForSale"))
            .setAvailableForPurchase(validator.requiredBoolean(json, "availableForPurchase"))
            .addAllUnits(units(json, validator));
        return json.get("warrantyMonths") == null ? request
            : request.setWarrantyMonths(validator.optionalInt(json, "warrantyMonths"));
    }

    /** Absent: the product is only bought and sold in its own. */
    private static List<ProductUnitConversion> units(Map<String, Object> json, RequestValidator validator) {
        var result = new ArrayList<ProductUnitConversion>();
        if (json.get("units") == null) return result;
        var units = validator.objectList(json, "units", MAX_UNITS);
        for (int i = 0; i < units.size(); i++) {
            var unit = units.get(i);
            if (unit == null) continue;
            var unitValidator = validator.atPath("units[" + i + "]");
            unitValidator.onlyAllowed(unit, UNIT_PROPERTIES);
            result.add(ProductUnitConversion.newBuilder()
                .setUnit(unitValidator.enumParam("unit", unitValidator.requiredText(unit, "unit"), ProductRestMapper::parseUnit,
                    ProductUnit.PRODUCT_UNIT_UNSPECIFIED, ProductRestMapper.UNITS))
                .setFactor(orEmpty(unitValidator.requiredText(unit, "factor")))
                .setBarcode(unitValidator.optionalText(unit, "barcode"))
                .setForPurchase(unitValidator.requiredBoolean(unit, "forPurchase"))
                .setForSale(unitValidator.requiredBoolean(unit, "forSale"))
                .build());
        }
        return result;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Set<String> with(Set<String> properties, String extra) {
        return Stream.concat(properties.stream(), Stream.of(extra)).collect(Collectors.toUnmodifiableSet());
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
