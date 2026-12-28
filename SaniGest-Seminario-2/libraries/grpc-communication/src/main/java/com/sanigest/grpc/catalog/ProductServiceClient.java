package com.sanigest.grpc.catalog;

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
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de productos y servicios (catalog-service). El canal pertenece al llamador;
 * cada llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de
 * correlación.
 * <p>
 * No reintenta: un {@code DEADLINE_EXCEEDED} o {@code UNAVAILABLE} no garantiza que el artículo no se haya registrado,
 * y repetir un alta sin SKU lo duplica.
 */
public class ProductServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public ProductServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void createProduct(CreateProductRequest request, String authorization,
            StreamObserver<ProductResponse> observer) {
        authenticatedStub(authorization).createProduct(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void importProducts(ImportProductsRequest request, String authorization,
            StreamObserver<ImportProductsResponse> observer) {
        authenticatedStub(authorization).importProducts(request, observer);
    }

    /** Lectura. */
    public void listProducts(ListProductsRequest request, String authorization,
            StreamObserver<ListProductsResponse> observer) {
        authenticatedStub(authorization).listProducts(request, observer);
    }

    /** Lectura de los indicadores de la empresa. */
    public void getProductSummary(GetProductSummaryRequest request, String authorization,
            StreamObserver<ProductSummaryResponse> observer) {
        authenticatedStub(authorization).getProductSummary(request, observer);
    }

    /** Lectura de la ficha. */
    public void getProduct(GetProductRequest request, String authorization, StreamObserver<ProductResponse> observer) {
        authenticatedStub(authorization).getProduct(request, observer);
    }

    /**
     * Variante bloqueante de la ficha para servicios con hilos bloqueantes (Spring MVC + JPA), acotada por el mismo
     * deadline. No usar sobre event loops reactivos.
     *
     * @throws io.grpc.StatusRuntimeException con el código de estado devuelto o generado por gRPC
     */
    public ProductResponse getProduct(GetProductRequest request, String authorization) {
        return blockingStub(authorization).getProduct(request);
    }

    /** Bloqueante. Idempotente por {@code reservation_id}. */
    public ReserveStockResponse reserveStock(ReserveStockRequest request, String authorization) {
        return blockingStub(authorization).reserveStock(request);
    }

    /** Bloqueante. Idempotente. */
    public void releaseStock(ReleaseStockRequest request, String authorization) {
        blockingStub(authorization).releaseStock(request);
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void updateProduct(UpdateProductRequest request, String authorization,
            StreamObserver<ProductResponse> observer) {
        authenticatedStub(authorization).updateProduct(request, observer);
    }

    /** Escritura idempotente por {@code idempotency_key}. */
    public void adjustStock(AdjustStockRequest request, String authorization,
            StreamObserver<StockAdjustmentResponse> observer) {
        authenticatedStub(authorization).adjustStock(request, observer);
    }

    /** Lectura del historial de existencias de un artículo. */
    public void listStockMovements(ListStockMovementsRequest request, String authorization,
            StreamObserver<ListStockMovementsResponse> observer) {
        authenticatedStub(authorization).listStockMovements(request, observer);
    }

    private ProductServiceGrpc.ProductServiceBlockingStub blockingStub(String authorization) {
        return GrpcClient.withTimeout(ProductServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private ProductServiceGrpc.ProductServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(ProductServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
