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
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC. El JWT ya fue validado por {@code GrpcAuthenticationInterceptor} y el servicio llamante por
 * {@code ServiceAuthenticationInterceptor}; aquí se reenvía ese mismo JWT a User, Company y Purchasing Service.
 * <p>
 * Solo se registran IDs, códigos y duración: nunca costos ni precios.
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
    private static final String MOVEMENTS = "ListStockMovements";
    private static final String ADJUST = "AdjustStock";
    private static final String RESERVE = "ReserveStock";
    private static final String RELEASE = "ReleaseStock";

    private final ProductGrpcMapper mapper;
    private final ProductFacade products;
    private final CatalogOperationMetrics metrics;

    public ProductGrpcService(ProductGrpcMapper mapper, ProductFacade products, CatalogOperationMetrics metrics) {
        this.mapper = mapper;
        this.products = products;
        this.metrics = metrics;
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void createProduct(CreateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer,
            () -> mapper.toResponse(products.create(mapper.toCommand(request), authorization())),
            listener(CREATE, response ->
                log.info("CreateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void importProducts(ImportProductsRequest request, StreamObserver<ImportProductsResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer,
            () -> mapper.toResponse(products.importAll(request.getCompanyId(), mapper.toCommands(request),
                request.getValidateOnly(), authorization())),
            listener(IMPORT, response -> {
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
            listener(LIST, response -> {}));
    }

    @Override
    public void getProductSummary(GetProductSummaryRequest request, StreamObserver<ProductSummaryResponse> observer) {
        GrpcUnaryHandler.unary(log, SUMMARY, observer,
            () -> mapper.toResponse(products.summary(companyId(request.getCompanyId()), authorization())),
            listener(SUMMARY, response -> {}));
    }

    /** Ficha completa, con la versión que exige la edición. */
    @Override
    public void getProduct(GetProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer,
            () -> mapper.toResponse(products.get(companyId(request.getCompanyId()),
                mapper.toProductId(request.getProductId()), authorization())),
            listener(GET, response -> {}));
    }

    /** Historial de existencias de un artículo. */
    @Override
    public void listStockMovements(ListStockMovementsRequest request,
            StreamObserver<ListStockMovementsResponse> observer) {
        GrpcUnaryHandler.unary(log, MOVEMENTS, observer,
            () -> mapper.toMovementsResponse(products.movements(mapper.toQuery(request), authorization())),
            listener(MOVEMENTS, response -> {}));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void updateProduct(UpdateProductRequest request, StreamObserver<ProductResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer,
            () -> mapper.toResponse(products.update(mapper.toCommand(request), authorization())),
            listener(UPDATE, response ->
                log.info("UpdateProduct: companyId={}, productId={}", response.getCompanyId(), response.getId())));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void adjustStock(AdjustStockRequest request, StreamObserver<StockAdjustmentResponse> observer) {
        GrpcUnaryHandler.unary(log, ADJUST, observer,
            () -> mapper.toResponse(products.adjustStock(mapper.toCommand(request), authorization())),
            listener(ADJUST, response -> log.info("AdjustStock: companyId={}, number={}, counted={}, changed={}",
                request.getCompanyId(), response.getNumber(), response.getCountedProducts(),
                response.getChangedProducts())));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void reserveStock(ReserveStockRequest request, StreamObserver<ReserveStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RESERVE, observer,
            () -> mapper.toResponse(products.reserveStock(mapper.toReservation(request), authorization())),
            listener(RESERVE, response -> {}));
    }

    @Override
    public void releaseStock(ReleaseStockRequest request, StreamObserver<ReleaseStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RELEASE, observer, () -> {
            products.releaseStock(companyId(request.getCompanyId()),
                mapper.toReservationId(request.getReservationId()), authorization());
            return ReleaseStockResponse.getDefaultInstance();
        }, listener(RELEASE, response -> {}));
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

    private <T> GrpcUnaryHandler.Listener<T> listener(String operation, Consumer<T> onSuccess) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(T response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
                onSuccess.accept(response);
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
