package com.sanigest.grpc.catalog;

import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CloseStockTransferRequest;
import com.sanigest.contract.catalog.v1.CreateStockTransferRequest;
import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.ExportKardexRequest;
import com.sanigest.contract.catalog.v1.FindStockedSerialsRequest;
import com.sanigest.contract.catalog.v1.FindStockedSerialsResponse;
import com.sanigest.contract.catalog.v1.GetKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexResponse;
import com.sanigest.contract.catalog.v1.GetStockTransferRequest;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.KardexExport;
import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListStockLotsRequest;
import com.sanigest.contract.catalog.v1.ListStockLotsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ListStockSerialsRequest;
import com.sanigest.contract.catalog.v1.ListStockSerialsResponse;
import com.sanigest.contract.catalog.v1.ListStockTransfersRequest;
import com.sanigest.contract.catalog.v1.ListStockTransfersResponse;
import com.sanigest.contract.catalog.v1.ListWarehousesRequest;
import com.sanigest.contract.catalog.v1.ListWarehousesResponse;
import com.sanigest.contract.catalog.v1.ReceiveStockTransferRequest;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.RevalueStockRequest;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockLevel;
import com.sanigest.contract.catalog.v1.StockRevaluationResponse;
import com.sanigest.contract.catalog.v1.StockTransfer;
import com.sanigest.contract.catalog.v1.StockTransferActionRequest;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.contract.catalog.v1.UpdateStockTransferRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
import com.sanigest.contract.catalog.v1.Warehouse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/** Reusable client of the inventory gRPC contract (catalog-service). Same rules as {@link ProductServiceClient}. */
public class InventoryServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public InventoryServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Blocking: do not use on reactive event loops. Idempotent by {@code reservation_id}. */
    public ReserveStockResponse reserveStock(ReserveStockRequest request, String authorization) {
        return blockingStub(authorization).reserveStock(request);
    }

    /** Blocking. Idempotent. */
    public void releaseStock(ReleaseStockRequest request, String authorization) {
        blockingStub(authorization).releaseStock(request);
    }

    /** Blocking read. */
    public Warehouse getWarehouse(GetWarehouseRequest request, String authorization) {
        return blockingStub(authorization).getWarehouse(request);
    }

    /** Reads an item's stock history. */
    public void listStockMovements(ListStockMovementsRequest request, String authorization,
            StreamObserver<ListStockMovementsResponse> observer) {
        stub(authorization).listStockMovements(request, observer);
    }

    /** Read. */
    public void getKardex(GetKardexRequest request, String authorization, StreamObserver<GetKardexResponse> observer) {
        stub(authorization).getKardex(request, observer);
    }

    /** Read. */
    public void exportKardex(ExportKardexRequest request, String authorization, StreamObserver<KardexExport> observer) {
        stub(authorization).exportKardex(request, observer);
    }

    /** Write idempotent by {@code idempotency_key}. */
    public void revalueStock(RevalueStockRequest request, String authorization,
            StreamObserver<StockRevaluationResponse> observer) {
        stub(authorization).revalueStock(request, observer);
    }

    /** Write idempotent by {@code idempotency_key}. */
    public void adjustStock(AdjustStockRequest request, String authorization,
            StreamObserver<StockAdjustmentResponse> observer) {
        stub(authorization).adjustStock(request, observer);
    }

    /** Read. */
    public void listWarehouses(ListWarehousesRequest request, String authorization,
            StreamObserver<ListWarehousesResponse> observer) {
        stub(authorization).listWarehouses(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void createWarehouse(CreateWarehouseRequest request, String authorization,
            StreamObserver<Warehouse> observer) {
        stub(authorization).createWarehouse(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void updateWarehouse(UpdateWarehouseRequest request, String authorization,
            StreamObserver<Warehouse> observer) {
        stub(authorization).updateWarehouse(request, observer);
    }

    /** Read. */
    public void listStockLevels(ListStockLevelsRequest request, String authorization,
            StreamObserver<ListStockLevelsResponse> observer) {
        stub(authorization).listStockLevels(request, observer);
    }

    public void listStockLots(ListStockLotsRequest request, String authorization, StreamObserver<ListStockLotsResponse> observer) {
        stub(authorization).listStockLots(request, observer);
    }

    /** Read. */
    public FindStockedSerialsResponse findStockedSerials(FindStockedSerialsRequest request, String authorization) {
        return blockingStub(authorization).findStockedSerials(request);
    }

    /** Read. */
    public void listStockSerials(ListStockSerialsRequest request, String authorization,
            StreamObserver<ListStockSerialsResponse> observer) {
        stub(authorization).listStockSerials(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void updateStockLevel(UpdateStockLevelRequest request, String authorization,
            StreamObserver<StockLevel> observer) {
        stub(authorization).updateStockLevel(request, observer);
    }

    /** Read. */
    public void listStockTransfers(ListStockTransfersRequest request, String authorization,
            StreamObserver<ListStockTransfersResponse> observer) {
        stub(authorization).listStockTransfers(request, observer);
    }

    /** Read. */
    public void getStockTransfer(GetStockTransferRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).getStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void createStockTransfer(CreateStockTransferRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).createStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void updateStockTransfer(UpdateStockTransferRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).updateStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void sendStockTransfer(StockTransferActionRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).sendStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void receiveStockTransfer(ReceiveStockTransferRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).receiveStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void closeStockTransfer(CloseStockTransferRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).closeStockTransfer(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void cancelStockTransfer(StockTransferActionRequest request, String authorization,
            StreamObserver<StockTransfer> observer) {
        stub(authorization).cancelStockTransfer(request, observer);
    }

    private InventoryServiceGrpc.InventoryServiceBlockingStub blockingStub(String authorization) {
        return GrpcClient.withTimeout(InventoryServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private InventoryServiceGrpc.InventoryServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(InventoryServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
