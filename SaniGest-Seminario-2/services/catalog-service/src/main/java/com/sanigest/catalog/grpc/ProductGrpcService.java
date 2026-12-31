package com.sanigest.catalog.grpc;

import com.sanigest.catalog.mappers.ProductGrpcMapper;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
import com.sanigest.catalog.service.ProductFacade;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetProductSummaryRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductServiceGrpc;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReleaseStockResponse;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer. {@code GrpcAuthenticationInterceptor} already validated the JWT and
 * {@code ServiceAuthenticationInterceptor} the calling service; here that same JWT is forwarded to User, Company
 * and Purchasing Service.
 * <p>
 * Only IDs, codes and duration are logged: never costs or prices.
 */
@Component
public class ProductGrpcService extends ProductServiceGrpc.ProductServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ProductGrpcService.class);
    private static final String CREATE = "CreateProduct";
    private static final String IMPORT = "ImportProducts";
    private static final String LIST = "ListProducts";
    private static final String SUMMARY = "GetProductSummary";
    private static final String GET = "GetProduct";
    private static final String UPDATE = "UpdateProduct";

    private final ProductGrpcMapper mapper;
    private final ProductFacade products;
    private final CatalogOperationMetrics metrics;
    private final InventoryServiceGrpc.AsyncService inventory;

    public ProductGrpcService(ProductGrpcMapper mapper, ProductFacade products, CatalogOperationMetrics metrics,
            InventoryServiceGrpc.AsyncService inventory) {
        this.mapper = mapper;
        this.products = products;
        this.metrics = metrics;
        this.inventory = inventory;
    }

    /** The response is emitted after the commit. */
    @Override
    public void createProduct(CreateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer,
            () -> mapper.toResponse(products.create(mapper.toCommand(request), authorization())),
            metrics.listener(CREATE, response ->
                log.info("CreateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    /** The response is emitted after the commit. */
    @Override
    public void importProducts(ImportProductsRequest request, StreamObserver<ImportProductsResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer,
            () -> mapper.toResponse(products.importAll(request.getCompanyId(), mapper.toCommands(request),
                request.getValidateOnly(), authorization())),
            metrics.listener(IMPORT, response -> {
                if (!request.getValidateOnly()) {
                    log.info("ImportProducts: companyId={}, new={}, existing={}", request.getCompanyId(),
                        response.getNewCount(), response.getExistingRowsCount());
                }
            }));
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<ListProductsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(products.list(mapper.toQuery(request), authorization(), mapper::toListItem)),
            metrics.listener(LIST, response -> {}));
    }

    @Override
    public void getProductSummary(GetProductSummaryRequest request, StreamObserver<ProductSummaryResponse> observer) {
        GrpcUnaryHandler.unary(log, SUMMARY, observer,
            () -> mapper.toResponse(products.summary(companyId(request.getCompanyId()), authorization())),
            metrics.listener(SUMMARY, response -> {}));
    }

    /** Full record, with the version that editing requires. */
    @Override
    public void getProduct(GetProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer,
            () -> mapper.toResponse(products.get(companyId(request.getCompanyId()),
                mapper.toProductId(request.getProductId()), authorization())),
            metrics.listener(GET, response -> {}));
    }

    /** The response is emitted after the commit. */
    @Override
    public void updateProduct(UpdateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer,
            () -> mapper.toResponse(products.update(mapper.toCommand(request), authorization())),
            metrics.listener(UPDATE, response ->
                log.info("UpdateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    // ---- Operations that moved to InventoryService: they stay until every caller uses it (INV-01) ----

    @Override
    public void listStockMovements(ListStockMovementsRequest request,
            StreamObserver<ListStockMovementsResponse> observer) {
        inventory.listStockMovements(request, observer);
    }

    @Override
    public void adjustStock(AdjustStockRequest request, StreamObserver<StockAdjustmentResponse> observer) {
        inventory.adjustStock(request, observer);
    }

    @Override
    public void reserveStock(ReserveStockRequest request, StreamObserver<ReserveStockResponse> observer) {
        inventory.reserveStock(request, observer);
    }

    @Override
    public void releaseStock(ReleaseStockRequest request, StreamObserver<ReleaseStockResponse> observer) {
        inventory.releaseStock(request, observer);
    }

    private static String authorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private static long companyId(long value) {
        if (value <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        return value;
    }
}
