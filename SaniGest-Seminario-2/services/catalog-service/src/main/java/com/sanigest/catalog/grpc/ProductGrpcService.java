package com.sanigest.catalog.grpc;

import com.sanigest.catalog.mappers.ProductGrpcMapper;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
import com.sanigest.catalog.utils.facade.ProductFacade;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetProductSummaryRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductServiceGrpc;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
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

    public ProductGrpcService(ProductGrpcMapper mapper, ProductFacade products, CatalogOperationMetrics metrics) {
        this.mapper = mapper;
        this.products = products;
        this.metrics = metrics;
    }

    /** The response is emitted after the commit. */
    @Override
    public void createProduct(CreateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer,
            () -> mapper.toResponse(products.create(mapper.toCommand(request), currentAuthorization())),
            metrics.metricsListener(CREATE, response ->
                log.info("CreateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    /** The response is emitted after the commit. */
    @Override
    public void importProducts(ImportProductsRequest request, StreamObserver<ImportProductsResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer,
            () -> mapper.toResponse(products.importAll(request.getCompanyId(), mapper.toCommands(request),
                request.getValidateOnly(), currentAuthorization())),
            metrics.metricsListener(IMPORT, response -> {
                if (!request.getValidateOnly()) {
                    log.info("ImportProducts: companyId={}, new={}, existing={}", request.getCompanyId(),
                        response.getNewCount(), response.getExistingRowsCount());
                }
            }));
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<ListProductsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(products.list(mapper.toQuery(request), currentAuthorization(),
                mapper::toListItem)),
            metrics.metricsListener(LIST, response -> {}));
    }

    @Override
    public void getProductSummary(GetProductSummaryRequest request, StreamObserver<ProductSummaryResponse> observer) {
        GrpcUnaryHandler.unary(log, SUMMARY, observer,
            () -> mapper.toResponse(products.getSummary(companyId(request.getCompanyId()), currentAuthorization())),
            metrics.metricsListener(SUMMARY, response -> {}));
    }

    /** Full record, with the version that editing requires. */
    @Override
    public void getProduct(GetProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer,
            () -> mapper.toResponse(products.get(companyId(request.getCompanyId()),
                mapper.toProductId(request.getProductId()), currentAuthorization())),
            metrics.metricsListener(GET, response -> {}));
    }

    /** The response is emitted after the commit. */
    @Override
    public void updateProduct(UpdateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer,
            () -> mapper.toResponse(products.update(mapper.toCommand(request), currentAuthorization())),
            metrics.metricsListener(UPDATE, response ->
                log.info("UpdateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private static long companyId(long value) {
        if (value <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        return value;
    }
}
