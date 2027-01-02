package com.sanigest.gateway.controllers.catalog;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.catalog.v1.*;
import com.sanigest.contract.catalog.v1.CategoryKind;
import com.sanigest.contract.catalog.v1.CreateProductBrandRequest;
import com.sanigest.contract.catalog.v1.CreateProductCategoryRequest;
import com.sanigest.contract.catalog.v1.ListProductBrandsRequest;
import com.sanigest.contract.catalog.v1.ListProductBrandsResponse;
import com.sanigest.contract.catalog.v1.ListProductCategoriesRequest;
import com.sanigest.contract.catalog.v1.ListProductCategoriesResponse;
import com.sanigest.contract.catalog.v1.ListStockSerialsRequest;
import com.sanigest.contract.catalog.v1.ListStockSerialsResponse;
import com.sanigest.contract.catalog.v1.ProductBrandResponse;
import com.sanigest.contract.catalog.v1.ProductCategoryResponse;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.contract.catalog.v1.StockSerial;
import com.sanigest.contract.catalog.v1.UpdateProductBrandRequest;
import com.sanigest.contract.catalog.v1.UpdateProductCategoryRequest;
import com.sanigest.gateway.controllers.inventory.KardexGatewayController;
import com.sanigest.gateway.controllers.inventory.StockLevelGatewayController;
import com.sanigest.gateway.controllers.inventory.StockLotGatewayController;
import com.sanigest.gateway.controllers.inventory.StockSerialGatewayController;
import com.sanigest.gateway.controllers.inventory.WarehouseGatewayController;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * {@code /companies/{companyId}/products} against a simulated gRPC Catalog Service: form of the request, forwarding
 * of the Authorization header, mapping of the response and of the errors.
 */
class ProductGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String PRODUCT_ID = "7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10";
    private static final String CATEGORY_ID = "7c0f3f0e-9e57-4a39-8d4e-3a7f6a1f2b10";
    private static final String BRAND_ID = "2d5b7f4c-6a0e-4f0e-9a53-1f7e1b7c9d21";
    private static final String SUPPLIER_ID = "2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";
    private static final String WAREHOUSE_ID = "0b7f3a52-8c1d-4c55-9e0a-7d5f1c2b3a49";
    private static final ProductAttribute SIZE = ProductAttribute.newBuilder().setName("Talla").addAllValues(List.of("S", "M")).build();
    private static final ProductUnitConversion PACK = ProductUnitConversion.newBuilder().setUnit(ProductUnit.PRODUCT_UNIT_PACKAGE)
        .setFactor("12").setBarcode("7460").setForPurchase(true).build();
    private static final String COLLECTION = "/companies/10/products";
    private static final String DETAIL = COLLECTION + "/" + PRODUCT_ID;

    private final List<Object> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(),
            ServerInterceptors.intercept(new Backend(), capture),
            ServerInterceptors.intercept(new InventoryBackend(), capture)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new ProductGatewayController(new ProductServiceClient(channel, Duration.ofSeconds(5)),
                    new InventoryServiceClient(channel, Duration.ofSeconds(5))),
                new ProductCategoryGatewayController(new ProductServiceClient(channel, Duration.ofSeconds(5))),
                new ProductVariantGatewayController(new ProductServiceClient(channel, Duration.ofSeconds(5))),
                new ProductBrandGatewayController(new ProductServiceClient(channel, Duration.ofSeconds(5))),
                new WarehouseGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))),
                new StockLevelGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))),
                new StockLotGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))),
                new StockSerialGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))),
                new KardexGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void everyOperationRequiresAuthorization() {
        webClient.get().uri(COLLECTION).exchange().expectStatus().isUnauthorized();
        webClient.get().uri(COLLECTION + "/summary").exchange().expectStatus().isUnauthorized();
        webClient.get().uri(DETAIL).exchange().expectStatus().isUnauthorized();
        webClient.post().uri(COLLECTION).contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json").exchange()
            .expectStatus().isUnauthorized();
        webClient.put().uri(DETAIL).contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json").exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void createsForwardingEveryField() {
        var body = product();
        body.putAll(Map.of("sku", "TIN-1", "categoryId", CATEGORY_ID, "barcode", "746", "description", "D",
            "initialStock", "3", "minStock", "5", "maxStock", "10", "location", "A1", "mainSupplierId", SUPPLIER_ID));
        body.put("brandId", BRAND_ID);
        body.put("tracking", "SERIAL");
        body.put("warrantyMonths", 12);
        body.put("warehouseId", SUPPLIER_ID);
        send("POST", COLLECTION, body).expectStatus().isCreated().expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Item created")
            .jsonPath("$.data.id").isEqualTo(PRODUCT_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.type").isEqualTo("PRODUCT")
            .jsonPath("$.data.categoryId").isEqualTo(CATEGORY_ID)
            .jsonPath("$.data.brandId").isEqualTo(BRAND_ID)
            .jsonPath("$.data.unit").isEqualTo("BOX")
            .jsonPath("$.data.finalPrice").isEqualTo("1475.00")
            .jsonPath("$.data.stockStatus").isEqualTo("LOW")
            .jsonPath("$.data.tracking").isEqualTo("SERIAL")
            .jsonPath("$.data.warrantyMonths").isEqualTo(12)
            .jsonPath("$.data.version").isEqualTo(0)
            .jsonPath("$.data.createdAt").isEqualTo("2026-12-19T14:00:00Z");

        assertEquals(List.of(TOKEN), receivedAuthorization);
        assertEquals(CreateProductRequest.newBuilder().setCompanyId(10).setType(ProductType.PRODUCT_TYPE_PRODUCT)
            .setName("Tinta").setSku("TIN-1").setCategoryId(CATEGORY_ID).setBrandId(BRAND_ID).setBarcode("746")
            .setUnit(ProductUnit.PRODUCT_UNIT_BOX).setDescription("D").setCost("850.00").setPrice("1250.00")
            .setTaxRate("18.00").setTrackInventory(true).setTracking(ProductTracking.PRODUCT_TRACKING_SERIAL).setWarrantyMonths(12).setInitialStock("3").setMinStock("5").setMaxStock("10")
            .setLocation("A1").setMainSupplierId(SUPPLIER_ID).setWarehouseId(SUPPLIER_ID).setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE)
            .setAvailableForSale(true).build(), received.get(0));
    }

    @Test
    void importsRowsWithTheFieldsOfTheCreationExceptTheSupplier() {
        var row = product();
        row.put("initialStock", "3");
        send("POST", COLLECTION + "/import", Map.of("rows", List.of(row))).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Import completed")
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows").isEmpty();
        var request = (ImportProductsRequest) received.get(0);
        assertEquals(10, request.getCompanyId());
        assertEquals("3", request.getRows(0).getInitialStock());

        row.put("mainSupplierId", SUPPLIER_ID);
        send("POST", COLLECTION + "/import", Map.of("rows", List.of(row))).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("rows[0].mainSupplierId: Field not allowed");
    }

    @Test
    void forwardsTheOtherUnits() {
        var body = product();
        body.put("units", List.of(Map.of("unit", "PACKAGE", "factor", "12", "barcode", "7460", "forPurchase", true, "forSale", false)));
        send("POST", COLLECTION, body).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.units[0].unit").isEqualTo("PACKAGE")
            .jsonPath("$.data.units[0].factor").isEqualTo("12")
            .jsonPath("$.data.units[0].forPurchase").isEqualTo(true)
            .jsonPath("$.data.units[0].forSale").isEqualTo(false);
        assertEquals(List.of(PACK), ((CreateProductRequest) received.get(0)).getUnitsList());

        body.put("units", List.of(Map.of("unit", "DOZEN", "factor", 12, "forSale", true, "size", "L")));
        send("POST", COLLECTION, body).expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo(
            "units[0].size: Field not allowed; units[0].unit: Value not allowed. Values: UNIT, BOX, PACKAGE, POUND, KILOGRAM, LITER, METER, "
                + "SERVICE, HOUR, DAY, MONTH, PROJECT; units[0].factor: Must be text; units[0].forPurchase: Required");
        assertEquals(1, received.size());
    }

    @Test
    void forwardsTheExemptMark() {
        var body = product();
        body.putAll(Map.of("taxRate", "0.00", "taxExempt", true));
        send("POST", COLLECTION, body).expectStatus().isCreated();
        assertTrue(((CreateProductRequest) received.get(0)).getTaxExempt());
    }

    @Test
    void emptyOptionalsAreNull() {
        var response = send("POST", COLLECTION, product()).expectStatus().isCreated().expectBody();
        for (String field : List.of("categoryId", "brandId", "barcode", "description", "maxStock", "location", "mainSupplierId",
                "mainSupplierName", "grossMargin")) {
            response.jsonPath("$.data." + field).isEqualTo(null);
        }
    }

    @Test
    void rejectsInvalidShapeWithoutCallingTheService() {
        send("POST", "/companies/abc/products", Map.of("version", 1)).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.message").isEqualTo("Validation error")
            .jsonPath("$.data").isEqualTo("companyId: Must be a positive ID; type: Required; name: Required; unit: Required; cost: Required; price: Required; taxRate: Required; trackInventory: Required; status: Required; availableForSale: Required; availableForPurchase: Required; version: Field not allowed");

        var body = product();
        body.putAll(Map.of("type", "UNSPECIFIED", "unit", "box", "cost", 850, "trackInventory", "true",
            "initialStock", 3));
        send("POST", COLLECTION, body).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("type: Value not allowed. Values: PRODUCT, SERVICE; unit: Value not allowed. Values: UNIT, BOX, PACKAGE, POUND, KILOGRAM, LITER, METER, SERVICE, HOUR, DAY, MONTH, PROJECT; cost: Must be text; trackInventory: Must be true or false; initialStock: Must be text");
        assertTrue(received.isEmpty());
    }

    @Test
    void listsForwardingFilters() {
        webClient.get().uri(COLLECTION + "?page=1&size=5&q={q}&type=SERVICE&stockStatus=AT_MINIMUM&status=INACTIVE"
                + "&sort=createdAt,desc&code={code}&parentId={parent}&variants=GROUPED", " tin ", " 746001 ", PRODUCT_ID).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Items retrieved")
            .jsonPath("$.data.items[0].sku").isEqualTo("SER-001")
            .jsonPath("$.data.items[0].type").isEqualTo("SERVICE")
            .jsonPath("$.data.items[0].stockStatus").isEqualTo(null)
            .jsonPath("$.data.items[0].currentStock").isEqualTo(null)
            .jsonPath("$.data.items[0].parentId").isEqualTo(null)
            .jsonPath("$.data.items[0].attributes[0].values[1]").isEqualTo("M")
            .jsonPath("$.data.items[0].variantCount").isEqualTo(5)
            .jsonPath("$.data.items[0].unit").isEqualTo("HOUR")
            .jsonPath("$.data.items[0].units[0].barcode").isEqualTo("7460")
            .jsonPath("$.data.totalElements").isEqualTo(6)
            .jsonPath("$.data.totalPages").isEqualTo(2);
        assertEquals(ListProductsRequest.newBuilder().setCompanyId(10).setPage(1).setSize(5).setQuery("tin").setCode("746001")
            .setType(ProductType.PRODUCT_TYPE_SERVICE).setStockStatus(StockStatus.STOCK_STATUS_AT_MINIMUM)
            .setStatus(ProductStatus.PRODUCT_STATUS_INACTIVE).setSort(ProductSort.PRODUCT_SORT_CREATED_AT_DESC)
            .setParentId(PRODUCT_ID).setVariants(ProductVariantFilter.PRODUCT_VARIANT_FILTER_GROUPED).build(),
            received.get(0));
    }

    @Test
    void listRejectsInvalidParams() {
        webClient.get().uri(COLLECTION + "?type=product&stockStatus=X&sort=sku,asc&size=101&variants=ALL")
            .header("Authorization", TOKEN)
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("size: Must be a whole number between 1 and 100; type: Value not allowed. Values: PRODUCT, SERVICE; stockStatus: Value not allowed. Values: AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK; sort: Value not allowed. Values: name,asc, createdAt,desc; variants: Value not allowed. Values: SELLABLE, GROUPED");
        assertTrue(received.isEmpty());
    }

    @Test
    void summaryIsNotAProductId() {
        webClient.get().uri(COLLECTION + "/summary").header("Authorization", TOKEN).exchange().expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Summary retrieved")
            .jsonPath("$.data.total").isEqualTo(6)
            .jsonPath("$.data.products").isEqualTo(5)
            .jsonPath("$.data.services").isEqualTo(1)
            .jsonPath("$.data.lowOrOutOfStock").isEqualTo(3);
        assertInstanceOf(GetProductSummaryRequest.class, received.get(0));
    }

    @Test
    void readsAndUpdates() {
        webClient.get().uri(DETAIL).header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Item retrieved")
            .jsonPath("$.data.version").isEqualTo(7);
        var body = product();
        body.put("version", 7);
        send("PUT", DETAIL, body).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Item updated")
            .jsonPath("$.data.version").isEqualTo(8);
        var request = (UpdateProductRequest) received.get(1);
        assertEquals(PRODUCT_ID, request.getProductId());
        assertEquals(7, request.getVersion());
        assertEquals(10, request.getProduct().getCompanyId());

        body.put("initialStock", "1");
        body.remove("version");
        send("PUT", DETAIL, body).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("version: Required; initialStock: Field not allowed");
    }

    @Test
    void createsTheChosenVariants() {
        send("POST", DETAIL + "/variants", Map.of("version", 3, "trackInventory", true, "minStock", "2",
            "attributes", List.of(Map.of("name", "Talla", "values", List.of("S", "M"))),
            "variants", List.of(Map.of("values", List.of("M"), "sku", "CAM-M", "price", "1500.00", "initialStock", "5"),
                Map.of("values", List.of("S"))))).expectStatus().isCreated().expectBody()
            .jsonPath("$.message").isEqualTo("Variants created")
            .jsonPath("$.data.hasVariants").isEqualTo(true)
            .jsonPath("$.data.attributes[0].name").isEqualTo("Talla")
            .jsonPath("$.data.parentId").isEqualTo(null);
        assertEquals(CreateProductVariantsRequest.newBuilder().setCompanyId(10).setProductId(PRODUCT_ID).setVersion(3)
            .setTrackInventory(true).setMinStock("2").addAttributes(SIZE)
            .addVariants(NewProductVariant.newBuilder().addValues("M").setSku("CAM-M").setPrice("1500.00").setInitialStock("5"))
            .addVariants(NewProductVariant.newBuilder().addValues("S")).build(), received.getFirst());
    }

    @Test
    void rejectsMalformedVariantsWithoutCallingTheService() {
        send("POST", DETAIL + "/variants", Map.of("trackInventory", true, "attributes", List.of(Map.of("values", List.of())),
            "variants", List.of(Map.of("values", List.of("M"), "name", "X", "price", 5)))).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("version: Required; attributes[0].name: Required; attributes[0].values: "
                + "Must be a list of between 1 and 100 items; variants[0].name: Field not allowed; variants[0].price: Must be text");
        webClient.post().uri(DETAIL + "/variants").contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void mapsServiceErrorsWithoutRetrying() {
        var body = product();
        body.put("version", 0);
        var expected = Map.of(Status.INVALID_ARGUMENT, 400, Status.PERMISSION_DENIED, 403, Status.NOT_FOUND, 404,
            Status.ALREADY_EXISTS, 409, Status.UNAVAILABLE, 503, Status.DEADLINE_EXCEEDED, 504);
        expected.forEach((status, http) -> {
            failWith.set(status);
            send("PUT", DETAIL, body).expectStatus().isEqualTo(http);
        });
        assertEquals(expected.size(), received.size(), "a write is never retried");
    }

    private static Map<String, Object> product() {
        return new HashMap<>(Map.of("type", "PRODUCT", "name", " Tinta ", "unit", "BOX", "cost", "850.00",
            "price", "1250.00", "taxRate", "18.00", "trackInventory", true, "status", "ACTIVE", "availableForSale", true,
            "availableForPurchase", false));
    }

    private WebTestClient.ResponseSpec send(String method, String uri, Map<String, Object> body) {
        return webClient.method(HttpMethod.valueOf(method)).uri(uri).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void listsStockMovementsWithSignedQuantitiesAndNullDocuments() {
        webClient.get().uri(DETAIL + "/stock-movements?page=1&size=5").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].kind").isEqualTo("SALE")
            .jsonPath("$.data.items[0].quantity").isEqualTo("-2.5")
            .jsonPath("$.data.items[0].documentNumber").isEqualTo("FAC-000001")
            .jsonPath("$.data.items[0].warehouseId").isEqualTo(WAREHOUSE_ID)
            .jsonPath("$.data.items[0].lots[0].lot").isEqualTo("L1")
            .jsonPath("$.data.items[0].lots[0].expiresOn").isEqualTo("2027-03-31")
            .jsonPath("$.data.items[0].lots[1].lot").isEqualTo(null)
            .jsonPath("$.data.items[1].lots").isEmpty()
            .jsonPath("$.data.items[1].kind").isEqualTo("INITIAL")
            .jsonPath("$.data.items[0].missing").isEqualTo("1")
            .jsonPath("$.data.items[1].documentId").isEqualTo(null)
            .jsonPath("$.data.items[1].missing").isEqualTo(null)
            .jsonPath("$.data.page").isEqualTo(1);
        webClient.get().uri(DETAIL + "/stock-movements?size=500").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
    }

    @Test
    void adjustsStockWithItsIdempotencyKey() {
        var body = Map.<String, Object>of("warehouseId", WAREHOUSE_ID, "reason", "LOSS", "notes", " Robo ", "lines",
            List.of(Map.of("productId", PRODUCT_ID, "lot", "L1", "expiresOn", "2027-03-31", "expectedStock", "3", "countedStock", "2.5")));
        webClient.post().uri(COLLECTION + "/stock-adjustments").header("Authorization", TOKEN)
            .header("Idempotency-Key", SUPPLIER_ID)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isCreated().expectBody()
            .jsonPath("$.data.number").isEqualTo("AJU-000001")
            .jsonPath("$.data.changedProducts").isEqualTo(1);
        assertEquals(AdjustStockRequest.newBuilder().setCompanyId(10).setIdempotencyKey(SUPPLIER_ID)
            .setReason(StockAdjustmentReason.STOCK_ADJUSTMENT_REASON_LOSS).setNotes("Robo").setWarehouseId(WAREHOUSE_ID)
            .addLines(StockAdjustmentLine.newBuilder().setProductId(PRODUCT_ID).setLot("L1").setExpiresOn("2027-03-31")
                .setExpectedStock("3").setCountedStock("2.5"))
            .build(), received.getLast());
    }

    @Test
    void rejectsAMalformedAdjustmentWithoutCallingTheService() {
        send("POST", COLLECTION + "/stock-adjustments", Map.of("reason", "GIFT", "lines",
            List.of(Map.of("productId", "x", "expectedStock", "3", "quantity", "2"))))
            .expectStatus().isBadRequest().expectBody().jsonPath("$.data").value(data -> {
                var text = data.toString();
                for (var field : List.of("Idempotency-Key: Required", "reason: ", "lines[0].productId: ",
                        "lines[0].quantity: Field not allowed", "lines[0].countedStock: Required")) {
                    assertTrue(text.contains(field), text);
                }
            });
        assertTrue(received.isEmpty());
    }

    // === Categories and brands ===

    @Test
    void listsCreatesAndUpdatesCategories() {
        String uri = "/companies/10/product-categories";
        webClient.get().uri(uri).exchange().expectStatus().isUnauthorized();
        webClient.get().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].systemCode").isEqualTo("TECHNOLOGY")
            .jsonPath("$.data[0].name").isEqualTo(null)
            .jsonPath("$.data[0].parentId").isEqualTo(null)
            .jsonPath("$.data[0].kind").isEqualTo("PRODUCT")
            .jsonPath("$.data[0].active").isEqualTo(true);

        send("POST", uri, Map.of("name", " Laptops ", "parentId", CATEGORY_ID, "kind", "PRODUCT")).expectStatus().isCreated()
            .expectBody().jsonPath("$.data.name").isEqualTo("Laptops").jsonPath("$.data.systemCode").isEqualTo(null);
        assertEquals(CreateProductCategoryRequest.newBuilder().setCompanyId(10).setName("Laptops").setParentId(CATEGORY_ID)
            .setKind(CategoryKind.CATEGORY_KIND_PRODUCT).build(), received.getLast());

        send("PUT", uri + "/" + CATEGORY_ID, Map.of("kind", "BOTH", "active", false, "version", 2)).expectStatus().isOk();
        assertEquals(UpdateProductCategoryRequest.newBuilder().setCompanyId(10).setCategoryId(CATEGORY_ID)
            .setKind(CategoryKind.CATEGORY_KIND_BOTH).setVersion(2).build(), received.getLast());

        int calls = received.size();
        send("POST", uri, Map.of("name", "X", "kind", "GIFT")).expectStatus().isBadRequest();
        send("POST", uri, Map.of("kind", "PRODUCT")).expectStatus().isBadRequest();
        send("PUT", uri + "/" + CATEGORY_ID, Map.of("name", "X", "kind", "BOTH")).expectStatus().isBadRequest();
        assertEquals(calls, received.size());
    }

    @Test
    void listsCreatesAndUpdatesBrands() {
        String uri = "/companies/10/product-brands";
        webClient.get().uri(uri).exchange().expectStatus().isUnauthorized();
        webClient.get().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].id").isEqualTo(BRAND_ID).jsonPath("$.data[0].name").isEqualTo("Dell");

        send("POST", uri, Map.of("name", " Dell ")).expectStatus().isCreated();
        assertEquals(CreateProductBrandRequest.newBuilder().setCompanyId(10).setName("Dell").build(), received.getLast());

        send("PUT", uri + "/" + BRAND_ID, Map.of("name", "Dell", "active", true, "version", 1)).expectStatus().isOk();
        assertEquals(UpdateProductBrandRequest.newBuilder().setCompanyId(10).setBrandId(BRAND_ID).setName("Dell")
            .setActive(true).setVersion(1).build(), received.getLast());

        int calls = received.size();
        send("POST", uri, Map.of("name", "Dell", "kind", "PRODUCT")).expectStatus().isBadRequest();
        send("PUT", uri + "/" + BRAND_ID, Map.of("active", true, "version", 1)).expectStatus().isBadRequest();
        assertEquals(calls, received.size());
    }

    // === Warehouses ===

    @Test
    void warehousesRequireAuthorization() {
        for (String uri : List.of("/companies/10/warehouses", "/companies/10/inventory/levels", "/companies/10/inventory/lots",
                "/companies/10/inventory/serials")) {
            webClient.get().uri(uri).exchange().expectStatus().isUnauthorized();
        }
        webClient.post().uri("/companies/10/warehouses").contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json")
            .exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void listsCreatesAndUpdatesWarehouses() {
        webClient.get().uri("/companies/10/warehouses").header("Authorization", TOKEN).exchange().expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data[0].code").isEqualTo("ALM-01")
            .jsonPath("$.data[0].name").isEqualTo(null)
            .jsonPath("$.data[0].isDefault").isEqualTo(true);

        send("POST", "/companies/10/warehouses", Map.of("code", "ALM-02", "name", " Sucursal ")).expectStatus().isCreated()
            .expectBody().jsonPath("$.data.name").isEqualTo("Sucursal");
        assertEquals(CreateWarehouseRequest.newBuilder().setCompanyId(10).setCode("ALM-02").setName("Sucursal").build(),
            received.getLast());

        send("PUT", "/companies/10/warehouses/" + WAREHOUSE_ID,
            Map.of("code", "ALM-01", "active", true, "isDefault", true, "version", 3)).expectStatus().isOk()
            .expectBody().jsonPath("$.data.version").isEqualTo(4);
        assertEquals(UpdateWarehouseRequest.newBuilder().setCompanyId(10).setWarehouseId(WAREHOUSE_ID).setCode("ALM-01")
            .setActive(true).setIsDefault(true).setVersion(3).build(), received.getLast());

        received.clear();
        send("POST", "/companies/10/warehouses", Map.of("code", "ALM-02", "isDefault", true)).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").value(data -> {
                assertTrue(data.toString().contains("name: Required"), data.toString());
                assertTrue(data.toString().contains("isDefault: Field not allowed"), data.toString());
            });
        assertTrue(received.isEmpty());
    }

    @Test
    void listsAndUpdatesStockByWarehouse() {
        webClient.get().uri("/companies/10/inventory/levels?warehouseId=" + WAREHOUSE_ID + "&productId=" + PRODUCT_ID
            + "&query= tin &stockStatus=LOW&allProducts=true&page=1&size=5")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].available").isEqualTo("2")
            .jsonPath("$.data.items[0].unit").isEqualTo("BOX")
            .jsonPath("$.data.items[0].tracking").isEqualTo("LOT")
            .jsonPath("$.data.items[0].stockStatus").isEqualTo("LOW")
            .jsonPath("$.data.items[0].location").isEqualTo(null)
            .jsonPath("$.data.totalElements").isEqualTo(6);
        assertEquals(ListStockLevelsRequest.newBuilder().setCompanyId(10).setWarehouseId(WAREHOUSE_ID).setProductId(PRODUCT_ID)
            .setQuery("tin").setStockStatus(StockStatus.STOCK_STATUS_LOW).setAllProducts(true).setPage(1).setSize(5).build(), received.getLast());

        send("PUT", "/companies/10/inventory/levels/" + PRODUCT_ID + "/" + WAREHOUSE_ID,
            Map.of("minStock", "4", "location", "A1", "version", 2)).expectStatus().isOk()
            .expectBody().jsonPath("$.data.minStock").isEqualTo("4").jsonPath("$.data.version").isEqualTo(3);
        assertEquals(UpdateStockLevelRequest.newBuilder().setCompanyId(10).setProductId(PRODUCT_ID)
            .setWarehouseId(WAREHOUSE_ID).setMinStock("4").setLocation("A1").setVersion(2).build(), received.getLast());

        received.clear();
        webClient.get().uri("/companies/10/inventory/levels?warehouseId=x&stockStatus=NONE")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        webClient.get().uri("/companies/10/inventory/levels?productId=x").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        // The stock is not edited here: only with an adjustment.
        send("PUT", "/companies/10/inventory/levels/" + PRODUCT_ID + "/" + WAREHOUSE_ID,
            Map.of("minStock", "4", "onHand", "9", "version", 2)).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void listsTheLots() {
        webClient.get().uri("/companies/10/inventory/lots?warehouseId=" + WAREHOUSE_ID + "&productId=" + PRODUCT_ID
                + "&query= l1 &expiresUntil=2027-04-30&page=1&size=5")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].lot").isEqualTo("L1")
            .jsonPath("$.data.items[0].expiresOn").isEqualTo("2027-03-31")
            .jsonPath("$.data.items[0].available").isEqualTo("3")
            .jsonPath("$.data.items[0].expired").isEqualTo(false)
            .jsonPath("$.data.items[1].lot").isEqualTo(null)
            .jsonPath("$.data.items[1].expiresOn").isEqualTo(null)
            .jsonPath("$.data.totalElements").isEqualTo(7);
        assertEquals(ListStockLotsRequest.newBuilder().setCompanyId(10).setWarehouseId(WAREHOUSE_ID).setProductId(PRODUCT_ID)
            .setQuery("l1").setExpiresUntil("2027-04-30").setPage(1).setSize(5).build(), received.getLast());

        received.clear();
        webClient.get().uri("/companies/10/inventory/lots?warehouseId=x&size=500").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void listsTheSerials() {
        webClient.get().uri("/companies/10/inventory/serials?warehouseId=" + WAREHOUSE_ID + "&productId=" + PRODUCT_ID
                + "&query= sn-1 &status=SOLD&page=1&size=5")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].serial").isEqualTo("SN-1")
            .jsonPath("$.data.items[0].status").isEqualTo("SOLD")
            .jsonPath("$.data.items[0].warehouseId").isEqualTo(null)
            .jsonPath("$.data.items[0].purchaseNumber").isEqualTo("CMP-000001")
            .jsonPath("$.data.items[0].saleNumber").isEqualTo("FAC-000001")
            .jsonPath("$.data.items[0].customerId").isEqualTo(SUPPLIER_ID)
            .jsonPath("$.data.items[0].warrantyUntil").isEqualTo("2027-12-31")
            .jsonPath("$.data.totalElements").isEqualTo(6);
        assertEquals(ListStockSerialsRequest.newBuilder().setCompanyId(10).setWarehouseId(WAREHOUSE_ID).setProductId(PRODUCT_ID)
            .setQuery("sn-1").setStatus(SerialStatus.SERIAL_STATUS_SOLD).setPage(1).setSize(5).build(), received.getLast());

        received.clear();
        webClient.get().uri("/companies/10/inventory/serials?productId=x&status=GONE").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void theKardexForwardsTheFilterAndHidesWhatDoesNotCome() {
        webClient.get().uri(DETAIL + "/kardex?from=2026-03-01&to=2026-03-31&kind=SALE&warehouseId=" + WAREHOUSE_ID
            + "&page=1&size=5")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].kind").isEqualTo("SALE")
            .jsonPath("$.data.items[0].quantity").isEqualTo("-1")
            .jsonPath("$.data.items[0].balance.quantity").isEqualTo("2")
            .jsonPath("$.data.items[0].value").isEmpty()
            .jsonPath("$.data.opening.quantity").isEqualTo("3")
            .jsonPath("$.data.closing.value").isEqualTo("66.67");
        var filter = GetKardexRequest.newBuilder().setCompanyId(10).setProductId(PRODUCT_ID).setFrom("2026-03-01")
            .setTo("2026-03-31").setKind(StockMovementKind.STOCK_MOVEMENT_KIND_SALE).setWarehouseId(WAREHOUSE_ID);
        assertEquals(filter.clone().setPage(1).setSize(5).build(), received.getLast());

        webClient.get().uri(DETAIL + "/kardex/export?language=en-US").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectHeader().contentType("text/csv;charset=UTF-8").expectBody(String.class).isEqualTo("a;b");
        assertEquals("en-US", ((ExportKardexRequest) received.getLast()).getLanguage());

        received.clear();
        for (String wrong : List.of("/kardex?kind=GIFT", "/kardex?warehouseId=x", "/kardex/export", "/kardex/export?language=fr")) {
            webClient.get().uri(DETAIL + wrong).header("Authorization", TOKEN).exchange().expectStatus().isBadRequest();
        }
        webClient.get().uri(DETAIL + "/kardex").exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void aRevaluationNeedsItsKeyAndItsReason() {
        var body = Map.of("productId", PRODUCT_ID, "unitCost", "12.50", "reason", "Error");
        webClient.post().uri("/companies/10/inventory/revaluations").header("Authorization", TOKEN)
            .header("Idempotency-Key", WAREHOUSE_ID).bodyValue(body).exchange().expectStatus().isCreated().expectBody()
            .jsonPath("$.data.number").isEqualTo("REV-000001").jsonPath("$.data.value").isEqualTo("37.50");
        assertEquals(RevalueStockRequest.newBuilder().setCompanyId(10).setIdempotencyKey(WAREHOUSE_ID).setProductId(PRODUCT_ID)
            .setUnitCost("12.50").setReason("Error").build(), received.getLast());

        received.clear();
        webClient.post().uri("/companies/10/inventory/revaluations").header("Authorization", TOKEN).bodyValue(body)
            .exchange()
            .expectStatus().isBadRequest();
        webClient.post().uri("/companies/10/inventory/revaluations").header("Authorization", TOKEN)
            .header("Idempotency-Key", WAREHOUSE_ID).bodyValue(Map.of("productId", PRODUCT_ID, "unitCost", "1")).exchange()
            .expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    private final class Backend extends ProductServiceGrpc.ProductServiceImplBase {

        @Override
        public void importProducts(ImportProductsRequest request, StreamObserver<ImportProductsResponse> observer) {
            respond(request, ImportProductsResponse.newBuilder().setNewCount(request.getRowsCount()).build(), observer);
        }

        @Override
        public void createProduct(CreateProductRequest request, StreamObserver<ProductResponse> observer) {
            respond(request, detail(request, 0), observer);
        }

        @Override
        public void getProduct(GetProductRequest request, StreamObserver<ProductResponse> observer) {
            respond(request, detail(CreateProductRequest.newBuilder().setCompanyId(request.getCompanyId())
                .setType(ProductType.PRODUCT_TYPE_PRODUCT).setUnit(ProductUnit.PRODUCT_UNIT_BOX)
                .setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE).setTaxRate("18.00").build(), 7), observer);
        }

        @Override
        public void updateProduct(UpdateProductRequest request, StreamObserver<ProductResponse> observer) {
            respond(request, detail(request.getProduct(), request.getVersion() + 1), observer);
        }

        @Override
        public void createProductVariants(CreateProductVariantsRequest request, StreamObserver<ProductResponse> observer) {
            respond(request, detail(CreateProductRequest.newBuilder().setCompanyId(request.getCompanyId())
                .setType(ProductType.PRODUCT_TYPE_PRODUCT).setUnit(ProductUnit.PRODUCT_UNIT_BOX)
                .setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE).setTaxRate("18.00").build(), request.getVersion() + 1).toBuilder()
                .addAllAttributes(request.getAttributesList()).setHasVariants(true).build(), observer);
        }

        @Override
        public void getProductSummary(GetProductSummaryRequest request, StreamObserver<ProductSummaryResponse> observer) {
            respond(request, ProductSummaryResponse.newBuilder().setTotal(6).setProducts(5).setServices(1)
                .setLowOrOutOfStock(3).build(), observer);
        }

        @Override
        public void listProducts(ListProductsRequest request, StreamObserver<ListProductsResponse> observer) {
            respond(request, ListProductsResponse.newBuilder()
                .addProducts(ProductListItem.newBuilder().setId(PRODUCT_ID).setSku("SER-001").setName("Consultoría")
                    .setType(ProductType.PRODUCT_TYPE_SERVICE).setCost("1.00").setPrice("2.00")
                    .setStatus(ProductStatus.PRODUCT_STATUS_INACTIVE).addAttributes(SIZE).setVariantCount(5)
                    .setUnit(ProductUnit.PRODUCT_UNIT_HOUR).addUnits(PACK))
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(6).setTotalPages(2)).build(),
                observer);
        }

        @Override
        public void listProductCategories(ListProductCategoriesRequest request,
                StreamObserver<ListProductCategoriesResponse> observer) {
            respond(request, ListProductCategoriesResponse.newBuilder().addCategories(ProductCategoryResponse.newBuilder()
                .setId(CATEGORY_ID).setCompanyId(10).setSystemCode("TECHNOLOGY").setKind(CategoryKind.CATEGORY_KIND_PRODUCT)
                .setActive(true)).build(), observer);
        }

        @Override
        public void createProductCategory(CreateProductCategoryRequest request,
                StreamObserver<ProductCategoryResponse> observer) {
            respond(request, ProductCategoryResponse.newBuilder().setId(CATEGORY_ID).setCompanyId(10)
                .setName(request.getName()).setParentId(request.getParentId()).setKind(request.getKind()).setActive(true)
                .build(), observer);
        }

        @Override
        public void updateProductCategory(UpdateProductCategoryRequest request,
                StreamObserver<ProductCategoryResponse> observer) {
            respond(request, ProductCategoryResponse.newBuilder().setId(request.getCategoryId()).setCompanyId(10)
                .setSystemCode("TECHNOLOGY").setKind(request.getKind()).setVersion(request.getVersion() + 1).build(), observer);
        }

        @Override
        public void listProductBrands(ListProductBrandsRequest request, StreamObserver<ListProductBrandsResponse> observer) {
            respond(request, ListProductBrandsResponse.newBuilder().addBrands(brand("Dell", 0)).build(), observer);
        }

        @Override
        public void createProductBrand(CreateProductBrandRequest request, StreamObserver<ProductBrandResponse> observer) {
            respond(request, brand(request.getName(), 0), observer);
        }

        @Override
        public void updateProductBrand(UpdateProductBrandRequest request, StreamObserver<ProductBrandResponse> observer) {
            respond(request, brand(request.getName(), request.getVersion() + 1), observer);
        }

        private ProductBrandResponse brand(String name, long version) {
            return ProductBrandResponse.newBuilder().setId(BRAND_ID).setCompanyId(10).setName(name).setActive(true)
                .setVersion(version).build();
        }

        private ProductResponse detail(CreateProductRequest request, long version) {
            return ProductResponse.newBuilder().setUpdatedAt(AT).setId(PRODUCT_ID).setCompanyId(request.getCompanyId())
                .setType(request.getType())
                .setName(request.getName()).setSku("PRO-001").setCategoryId(request.getCategoryId()).setBrandId(request.getBrandId())
                .setUnit(request.getUnit()).addAllUnits(request.getUnitsList())
                .setCost(request.getCost()).setPrice(request.getPrice()).setTaxRate(request.getTaxRate())
                .setTrackInventory(request.getTrackInventory())
                .setTracking(request.getTracking() == ProductTracking.PRODUCT_TRACKING_UNSPECIFIED
                    ? ProductTracking.PRODUCT_TRACKING_NONE : request.getTracking())
                .mergeFrom(request.hasWarrantyMonths() ? ProductResponse.newBuilder()
                    .setWarrantyMonths(request.getWarrantyMonths()).build() : ProductResponse.getDefaultInstance())
                .setStatus(request.getStatus()).setFinalPrice("1475.00")
                .setGrossProfit("400.00").setCurrentStock("3").setStockStatus(StockStatus.STOCK_STATUS_LOW)
                .setStockValue("2550.00").setVersion(version)
                .setCreatedAt(Timestamp.newBuilder().setSeconds(java.time.Instant.parse("2026-12-19T14:00:00Z")
                    .getEpochSecond())).build();
        }
    }

    private final class InventoryBackend extends InventoryServiceGrpc.InventoryServiceImplBase {

        @Override
        public void getKardex(GetKardexRequest request, StreamObserver<GetKardexResponse> observer) {
            respond(request, GetKardexResponse.newBuilder()
                .addEntries(KardexEntry.newBuilder().setId("2").setDate("2026-03-02").setQuantity("-1")
                    .setKind(StockMovementKind.STOCK_MOVEMENT_KIND_SALE).setWarehouseId(WAREHOUSE_ID)
                    .setBalance(KardexBalance.newBuilder().setQuantity("2")))
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(6).setTotalPages(2))
                .setOpening(KardexBalance.newBuilder().setQuantity("3"))
                .setClosing(KardexBalance.newBuilder().setQuantity("2").setValue("66.67")).build(), observer);
        }

        @Override
        public void exportKardex(ExportKardexRequest request, StreamObserver<KardexExport> observer) {
            respond(request, KardexExport.newBuilder().setContent(com.google.protobuf.ByteString.copyFromUtf8("a;b")).build(),
                observer);
        }

        @Override
        public void revalueStock(RevalueStockRequest request, StreamObserver<StockRevaluationResponse> observer) {
            respond(request, StockRevaluationResponse.newBuilder().setId(PRODUCT_ID).setNumber("REV-000001")
                .setProductId(request.getProductId()).setPreviousUnitCost("10.00").setUnitCost("12.50").setPreviousValue("30.00")
                .setValue("37.50").setCreatedAt(AT).build(), observer);
        }

        @Override
        public void adjustStock(AdjustStockRequest request, StreamObserver<StockAdjustmentResponse> observer) {
            respond(request, StockAdjustmentResponse.newBuilder().setId(PRODUCT_ID).setNumber("AJU-000001")
                .setCountedProducts(1).setChangedProducts(1).build(), observer);
        }

        @Override
        public void listStockMovements(ListStockMovementsRequest request,
                StreamObserver<ListStockMovementsResponse> observer) {
            respond(request, ListStockMovementsResponse.newBuilder()
                .addMovements(StockMovement.newBuilder().setId("2").setQuantity("-2.5").setStockAfter("0.5")
                    .setKind(StockMovementKind.STOCK_MOVEMENT_KIND_SALE).setDocumentId("d").setMissing("1")
                    .setDocumentNumber("FAC-000001").setWarehouseId(WAREHOUSE_ID)
                    .addLots(StockMovementLot.newBuilder().setLot("L1").setExpiresOn("2027-03-31").setQuantity("-2"))
                    .addLots(StockMovementLot.newBuilder().setQuantity("-0.5")))
                .addMovements(StockMovement.newBuilder().setId("1").setQuantity("3").setStockAfter("3")
                    .setKind(StockMovementKind.STOCK_MOVEMENT_KIND_INITIAL).setWarehouseId(WAREHOUSE_ID))
                .setPage(PageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize()).setTotalElements(7)
                    .setTotalPages(2))
                .build(), observer);
        }

        @Override
        public void listWarehouses(ListWarehousesRequest request, StreamObserver<ListWarehousesResponse> observer) {
            respond(request, ListWarehousesResponse.newBuilder()
                .addWarehouses(Warehouse.newBuilder().setId(WAREHOUSE_ID).setCompanyId(10).setCode("ALM-01").setActive(true)
                    .setIsDefault(true)).build(), observer);
        }

        @Override
        public void createWarehouse(CreateWarehouseRequest request, StreamObserver<Warehouse> observer) {
            respond(request, Warehouse.newBuilder().setId(WAREHOUSE_ID).setCompanyId(10).setCode(request.getCode())
                .setName(request.getName()).setActive(true).build(), observer);
        }

        @Override
        public void updateWarehouse(UpdateWarehouseRequest request, StreamObserver<Warehouse> observer) {
            respond(request, Warehouse.newBuilder().setId(WAREHOUSE_ID).setCompanyId(10).setCode(request.getCode())
                .setActive(request.getActive()).setVersion(request.getVersion() + 1).build(), observer);
        }

        @Override
        public void listStockLevels(ListStockLevelsRequest request, StreamObserver<ListStockLevelsResponse> observer) {
            respond(request, ListStockLevelsResponse.newBuilder().addLevels(level("5", 0))
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(6).setTotalPages(2)).build(), observer);
        }

        @Override
        public void listStockLots(ListStockLotsRequest request, StreamObserver<ListStockLotsResponse> observer) {
            respond(request, ListStockLotsResponse.newBuilder()
                .addLots(StockLot.newBuilder().setProductId(PRODUCT_ID).setProductName("Leche").setSku("LEC-1")
                    .setUnit(ProductUnit.PRODUCT_UNIT_BOX).setWarehouseId(WAREHOUSE_ID).setLot("L1").setExpiresOn("2027-03-31")
                    .setOnHand("5").setReserved("2").setAvailable("3"))
                .addLots(StockLot.newBuilder().setProductId(PRODUCT_ID).setProductName("Leche").setSku("LEC-1")
                    .setUnit(ProductUnit.PRODUCT_UNIT_BOX).setWarehouseId(WAREHOUSE_ID).setOnHand("1").setReserved("0").setAvailable("1"))
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(7).setTotalPages(2)).build(), observer);
        }

        @Override
        public void listStockSerials(ListStockSerialsRequest request, StreamObserver<ListStockSerialsResponse> observer) {
            respond(request, ListStockSerialsResponse.newBuilder()
                .addSerials(StockSerial.newBuilder().setProductId(PRODUCT_ID).setProductName("Laptop").setSku("LAP-1").setSerial("SN-1")
                    .setStatus(SerialStatus.SERIAL_STATUS_SOLD).setPurchaseId(PRODUCT_ID).setPurchaseNumber("CMP-000001")
                    .setSaleId(PRODUCT_ID).setSaleNumber("FAC-000001").setCustomerId(SUPPLIER_ID).setWarrantyUntil("2027-12-31"))
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(6).setTotalPages(2)).build(), observer);
        }

        @Override
        public void updateStockLevel(UpdateStockLevelRequest request, StreamObserver<StockLevel> observer) {
            respond(request, level(request.getMinStock(), request.getVersion() + 1), observer);
        }

        private static StockLevel level(String min, long version) {
            return StockLevel.newBuilder().setProductId(PRODUCT_ID).setProductName("Tinta").setSku("TIN-1")
                .setUnit(ProductUnit.PRODUCT_UNIT_BOX).setTracking(ProductTracking.PRODUCT_TRACKING_LOT).setWarehouseId(WAREHOUSE_ID)
                .setOnHand("3").setReserved("1").setExpired("0").setAvailable("2").setMinStock(min).setStockStatus(StockStatus.STOCK_STATUS_LOW).setVersion(version).build();
        }
    }

    private <T> void respond(Object request, T response, StreamObserver<T> observer) {
        received.add(request);
        Status failure = failWith.get();
        if (failure != null) {
            observer.onError(failure.asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }
}
