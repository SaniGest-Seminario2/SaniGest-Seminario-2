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
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockAdjustmentLine;
import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ProductRestMapper;
import com.sanigest.gateway.utils.RequestShape;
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
 * Productos y servicios de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a Catalog
 * Service, que valida el JWT y exige el permiso de cada operación en la empresa (Company Service). Aquí solo se valida
 * la forma: tipos, obligatorios, valores de enums y propiedades permitidas. Longitudes, montos, cantidades y las reglas
 * entre campos los valida el servicio.
 * <p>
 * No se reintenta: tras un 504 el artículo pudo haberse registrado, y repetir un alta sin {@code sku} lo duplica. El
 * ajuste de existencias sí puede repetirse con la misma {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/companies/{companyId}/products")
public class ProductGatewayController {

    static final String CREATED_MESSAGE = "Artículo registrado correctamente";
    static final String LISTED_MESSAGE = "Artículos obtenidos";
    static final String SUMMARY_MESSAGE = "Resumen obtenido";
    static final String READ_MESSAGE = "Artículo obtenido";
    static final String MOVEMENTS_MESSAGE = "Movimientos obtenidos";
    static final String UPDATED_MESSAGE = "Artículo actualizado correctamente";
    static final String CHECKED_MESSAGE = "Archivo comprobado";
    static final String IMPORTED_MESSAGE = "Importación completada";
    static final String ADJUSTED_MESSAGE = "Existencias ajustadas";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_ADJUSTMENT_LINES = 200;
    static final Set<String> ADJUSTMENT_PROPERTIES = Set.of("reason", "notes", "lines");
    static final Set<String> ADJUSTMENT_LINE_PROPERTIES = Set.of("productId", "expectedStock", "countedStock");
    static final int MAX_QUERY_LENGTH = 100;
    static final int MAX_CODE_LENGTH = 50;
    private static final Set<String> COMMON_PROPERTIES = Set.of("type", "name", "sku", "category", "barcode", "unit",
        "description", "cost", "price", "taxRate", "taxExempt", "trackInventory", "minStock", "maxStock", "location",
        "mainSupplierId", "status", "availableForSale", "availableForPurchase");
    /** La existencia inicial solo se fija en el alta. */
    static final Set<String> CREATE_PROPERTIES = with(COMMON_PROPERTIES, "initialStock");
    static final Set<String> UPDATE_PROPERTIES = with(COMMON_PROPERTIES, "version");
    static final Set<String> IMPORT_PROPERTIES = CREATE_PROPERTIES.stream()
        .filter(name -> !name.equals("mainSupplierId")).collect(Collectors.toUnmodifiableSet());

    private final ProductServiceClient client;

    public ProductGatewayController(ProductServiceClient client) {
        this.client = client;
    }

    /**
     * Listado paginado; exige {@code PRODUCTS_READ} (lo verifica Catalog Service). {@code q} busca en nombre, SKU y
     * categoría; {@code type}, {@code stockStatus} y {@code status} filtran; {@code sort} admite {@code name,asc} (por
     * defecto) o {@code createdAt,desc}. Lectura sin efectos: segura de reintentar.
     */
    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "stockStatus", required = false) String stockStatus,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = q == null ? "" : q.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("q: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        String exact = code == null ? "" : code.strip();
        if (exact.length() > MAX_CODE_LENGTH) {
            shape.add("code: No debe superar " + MAX_CODE_LENGTH + " caracteres");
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
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListProducts", observer -> client.listProducts(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ProductRestMapper::products);
    }

    /** Indicadores de toda la empresa, sin filtros; exige {@code PRODUCTS_READ}. Segura de reintentar. */
    @GetMapping("/summary")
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
     * Alta; exige {@code PRODUCTS_CREATE}. Sin {@code sku} lo genera el servicio; sin {@code initialStock} parte de 0.
     * Los booleanos y {@code status} son obligatorios: no hay valores por defecto que sorprendan.
     */
    @PostMapping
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
     * Importa un lote (Excel leído en el navegador): {@code rows}, entre 1 y 100 con el cuerpo del alta sin {@code mainSupplierId}. Todo o
     * nada; omite las que ya existen, así que repetirla no duplica. Con {@code validateOnly} solo comprueba. Exige
     * {@code PRODUCTS_CREATE}.
     */
    @PostMapping("/import")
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
     * Ficha; exige {@code PRODUCTS_READ}. Un {@code productId} que no es un UUID es 404, como cualquier artículo que no
     * existe en la empresa (lo decide el servicio, después de validar al usuario). Segura de reintentar.
     */
    @GetMapping("/{productId}")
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
     * Historial de existencias, del más reciente al más antiguo; exige {@code INVENTORY_READ}. 404 como la ficha. Segura
     * de reintentar.
     */
    @GetMapping("/{productId}/stock-movements")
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
        return unary("ListStockMovements", observer -> client.listStockMovements(request, authorization, observer),
            HttpStatus.OK, MOVEMENTS_MESSAGE, ProductRestMapper::movements);
    }

    /**
     * Corrige existencias con lo contado: un producto o un conteo de varios. Exige {@code INVENTORY_MANAGE} e
     * {@code Idempotency-Key}. 400 en {@code lines[i].countedStock} si las existencias ya no son {@code expectedStock}.
     */
    @PostMapping("/stock-adjustments")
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
                .addAllLines(adjustmentLines(json, shape));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                builder.setIdempotencyKey(shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = builder.build();
            return unary("AdjustStock", observer -> client.adjustStock(request, authorization, observer),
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
                .setExpectedStock(orEmpty(lineShape.requiredText(line, "expectedStock")))
                .setCountedStock(orEmpty(lineShape.requiredText(line, "countedStock")))
                .build());
        }
        return result;
    }

    /**
     * Cuerpo: el del alta sin {@code initialStock} y con {@code version} (obligatoria, la de la última ficha leída);
     * exige {@code PRODUCTS_UPDATE}. Reemplaza todos los campos editables: un opcional que no se envía queda vacío. 409
     * si la versión no es la vigente o si el SKU es de otro artículo de la empresa.
     */
    @PutMapping("/{productId}")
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
            .build();
    }

    /** Campos comunes del alta y la edición; los problemas de forma se acumulan en {@code shape}. */
    private static CreateProductRequest.Builder productRequest(long companyId, Map<String, Object> json,
            RequestShape shape) {
        return CreateProductRequest.newBuilder()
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
            .setMinStock(shape.optionalText(json, "minStock"))
            .setMaxStock(shape.optionalText(json, "maxStock"))
            .setLocation(shape.optionalText(json, "location"))
            .setMainSupplierId(shape.optionalText(json, "mainSupplierId"))
            .setStatus(shape.enumParam("status", shape.requiredText(json, "status"), ProductRestMapper::parseStatus,
                ProductStatus.PRODUCT_STATUS_UNSPECIFIED, ProductRestMapper.STATUSES))
            .setAvailableForSale(shape.requiredBoolean(json, "availableForSale"))
            .setAvailableForPurchase(shape.requiredBoolean(json, "availableForPurchase"));
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Set<String> with(Set<String> properties, String extra) {
        return Stream.concat(properties.stream(), Stream.of(extra)).collect(Collectors.toUnmodifiableSet());
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
