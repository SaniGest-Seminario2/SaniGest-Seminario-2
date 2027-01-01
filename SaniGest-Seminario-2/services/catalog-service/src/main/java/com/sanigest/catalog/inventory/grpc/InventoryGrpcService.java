package com.sanigest.catalog.inventory.grpc;

import com.sanigest.catalog.inventory.mappers.InventoryGrpcMapper;
import com.sanigest.catalog.inventory.mappers.StockTransferGrpcMapper;
import com.sanigest.catalog.inventory.utils.facade.InventoryFacade;
import com.sanigest.catalog.inventory.utils.facade.StockTransferFacade;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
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
import com.sanigest.contract.catalog.v1.ReleaseStockResponse;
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
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry of the inventory, with the same authentication as {@code ProductGrpcService}. Every response is emitted
 * after the commit.
 */
@Component
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(InventoryGrpcService.class);
    private static final String MOVEMENTS = "ListStockMovements";
    private static final String ADJUST = "AdjustStock";
    private static final String RESERVE = "ReserveStock";
    private static final String RELEASE = "ReleaseStock";

    private static final String WAREHOUSES = "ListWarehouses";
    private static final String GET_WAREHOUSE = "GetWarehouse";
    private static final String CREATE_WAREHOUSE = "CreateWarehouse";
    private static final String UPDATE_WAREHOUSE = "UpdateWarehouse";
    private static final String LEVELS = "ListStockLevels";
    private static final String LOTS = "ListStockLots";
    private static final String SERIALS = "ListStockSerials";
    private static final String STOCKED_SERIALS = "FindStockedSerials";
    private static final String UPDATE_LEVEL = "UpdateStockLevel";
    private static final String KARDEX = "GetKardex";
    private static final String EXPORT_KARDEX = "ExportKardex";
    private static final String REVALUE = "RevalueStock";

    private final InventoryGrpcMapper mapper;
    private final InventoryFacade inventory;
    private final StockTransferGrpcMapper transferMapper;
    private final StockTransferFacade transfers;
    private final CatalogOperationMetrics metrics;

    public InventoryGrpcService(InventoryGrpcMapper mapper, InventoryFacade inventory, StockTransferGrpcMapper transferMapper,
            StockTransferFacade transfers, CatalogOperationMetrics metrics) {
        this.mapper = mapper;
        this.inventory = inventory;
        this.transferMapper = transferMapper;
        this.transfers = transfers;
        this.metrics = metrics;
    }

    @Override
    public void listStockMovements(ListStockMovementsRequest request,
            StreamObserver<ListStockMovementsResponse> observer) {
        GrpcUnaryHandler.unary(log, MOVEMENTS, observer,
            () -> mapper.toMovementsResponse(inventory.listMovements(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(MOVEMENTS, response -> {}));
    }

    @Override
    public void adjustStock(AdjustStockRequest request, StreamObserver<StockAdjustmentResponse> observer) {
        GrpcUnaryHandler.unary(log, ADJUST, observer,
            () -> mapper.toResponse(inventory.adjust(mapper.toCommand(request), currentAuthorization())),
            metrics.metricsListener(ADJUST,
                response -> log.info("AdjustStock: companyId={}, number={}, counted={}, changed={}",
                request.getCompanyId(), response.getNumber(), response.getCountedProducts(),
                response.getChangedProducts())));
    }

    @Override
    public void reserveStock(ReserveStockRequest request, StreamObserver<ReserveStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RESERVE, observer,
            () -> mapper.toResponse(inventory.reserve(mapper.toReservation(request), currentAuthorization())),
            metrics.metricsListener(RESERVE, response -> {}));
    }

    @Override
    public void releaseStock(ReleaseStockRequest request, StreamObserver<ReleaseStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RELEASE, observer, () -> {
            inventory.release(InventoryGrpcMapper.companyId(request.getCompanyId()),
                mapper.toReservationId(request.getReservationId()), currentAuthorization());
            return ReleaseStockResponse.getDefaultInstance();
        }, metrics.metricsListener(RELEASE, response -> {}));
    }

    @Override
    public void listWarehouses(ListWarehousesRequest request, StreamObserver<ListWarehousesResponse> observer) {
        GrpcUnaryHandler.unary(log, WAREHOUSES, observer, () -> ListWarehousesResponse.newBuilder()
            .addAllWarehouses(inventory.listWarehouses(InventoryGrpcMapper.companyId(request.getCompanyId()),
                currentAuthorization())
                .stream().map(mapper::toResponse).toList()).build(),
            metrics.metricsListener(WAREHOUSES, response -> {}));
    }

    @Override
    public void getWarehouse(GetWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, GET_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.getWarehouse(InventoryGrpcMapper.companyId(request.getCompanyId()),
                mapper.toWarehouseId(request), currentAuthorization())),
            metrics.metricsListener(GET_WAREHOUSE, response -> {}));
    }

    @Override
    public void createWarehouse(CreateWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, CREATE_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.createWarehouse(mapper.toCommand(request), currentAuthorization())),
            metrics.metricsListener(CREATE_WAREHOUSE, response ->
                log.info("CreateWarehouse: companyId={}, warehouseId={}", response.getCompanyId(), response.getId())));
    }

    @Override
    public void updateWarehouse(UpdateWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.updateWarehouse(mapper.toWarehouseId(request.getWarehouseId()),
                mapper.toCommand(request), request.getVersion(), currentAuthorization())),
            metrics.metricsListener(UPDATE_WAREHOUSE, response ->
                log.info("UpdateWarehouse: companyId={}, warehouseId={}, active={}, default={}", response.getCompanyId(),
                    response.getId(), response.getActive(), response.getIsDefault())));
    }

    @Override
    public void listStockLevels(ListStockLevelsRequest request, StreamObserver<ListStockLevelsResponse> observer) {
        GrpcUnaryHandler.unary(log, LEVELS, observer,
            () -> mapper.toLevelsResponse(inventory.listStockLevels(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(LEVELS, response -> {}));
    }

    @Override
    public void listStockLots(ListStockLotsRequest request, StreamObserver<ListStockLotsResponse> observer) {
        GrpcUnaryHandler.unary(log, LOTS, observer,
            () -> mapper.toLotsResponse(inventory.listLots(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(LOTS, response -> {}));
    }

    @Override
    public void listStockSerials(ListStockSerialsRequest request, StreamObserver<ListStockSerialsResponse> observer) {
        GrpcUnaryHandler.unary(log, SERIALS, observer,
            () -> mapper.toSerialsResponse(inventory.listSerials(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(SERIALS, response -> {}));
    }

    @Override
    public void findStockedSerials(FindStockedSerialsRequest request, StreamObserver<FindStockedSerialsResponse> observer) {
        GrpcUnaryHandler.unary(log, STOCKED_SERIALS, observer,
            () -> mapper.toStockedResponse(inventory.stockedSerials(InventoryGrpcMapper.companyId(request.getCompanyId()),
                InventoryGrpcMapper.productId(request.getProductId()), mapper.toSerials(request.getSerialsList()),
                currentAuthorization())),
            metrics.metricsListener(STOCKED_SERIALS, response -> {}));
    }

    @Override
    public void updateStockLevel(UpdateStockLevelRequest request, StreamObserver<StockLevel> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_LEVEL, observer,
            () -> mapper.toResponse(inventory.updateLevel(mapper.toSettings(request),
                mapper.toWarehouseId(request.getWarehouseId()), request.getVersion(), currentAuthorization())),
            metrics.metricsListener(UPDATE_LEVEL, response -> {}));
    }

    @Override
    public void getKardex(GetKardexRequest request, StreamObserver<GetKardexResponse> observer) {
        GrpcUnaryHandler.unary(log, KARDEX, observer,
            () -> mapper.toResponse(inventory.getKardex(mapper.toQuery(request), currentAuthorization())),
            metrics.metricsListener(KARDEX, response -> {}));
    }

    @Override
    public void exportKardex(ExportKardexRequest request, StreamObserver<KardexExport> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_KARDEX, observer, () -> {
            String language = mapper.toLanguage(request);
            return mapper.toExport(inventory.exportKardex(mapper.toQuery(request.getFilter()), currentAuthorization()),
                language);
        }, metrics.metricsListener(EXPORT_KARDEX, response -> {}));
    }

    @Override
    public void revalueStock(RevalueStockRequest request, StreamObserver<StockRevaluationResponse> observer) {
        GrpcUnaryHandler.unary(log, REVALUE, observer,
            () -> mapper.toResponse(inventory.revalue(mapper.toCommand(request), currentAuthorization())),
            metrics.metricsListener(REVALUE,
                response -> log.info("RevalueStock: companyId={}, number={}", request.getCompanyId(),
                response.getNumber())));
    }

    @Override
    public void listStockTransfers(ListStockTransfersRequest request, StreamObserver<ListStockTransfersResponse> observer) {
        GrpcUnaryHandler.unary(log, "ListStockTransfers", observer,
            () -> transferMapper.toResponse(transfers.listTransfers(transferMapper.toQuery(request),
                currentAuthorization())),
            metrics.metricsListener("ListStockTransfers", response -> {}));
    }

    @Override
    public void getStockTransfer(GetStockTransferRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "GetStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.get(InventoryGrpcMapper.companyId(request.getCompanyId()),
                transferMapper.toId(request.getTransferId()), currentAuthorization())),
            metrics.metricsListener("GetStockTransfer", response -> {}));
    }

    @Override
    public void createStockTransfer(CreateStockTransferRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "CreateStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.create(transferMapper.toCommand(request.getCompanyId(), request.getDraft()),
                transferMapper.toKey(request.getIdempotencyKey()), currentAuthorization())),
            transferListener("CreateStockTransfer"));
    }

    @Override
    public void updateStockTransfer(UpdateStockTransferRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "UpdateStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.update(transferMapper.toId(request.getTransferId()),
                transferMapper.toCommand(request.getCompanyId(), request.getDraft()), request.getVersion(),
                currentAuthorization())),
            transferListener("UpdateStockTransfer"));
    }

    @Override
    public void sendStockTransfer(StockTransferActionRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "SendStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.send(transferMapper.toAction(request), currentAuthorization())),
            transferListener("SendStockTransfer"));
    }

    @Override
    public void receiveStockTransfer(ReceiveStockTransferRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "ReceiveStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.receive(transferMapper.toAction(request.getAction()),
                transferMapper.toArrived(request.getLinesList()), currentAuthorization())),
            transferListener("ReceiveStockTransfer"));
    }

    @Override
    public void closeStockTransfer(CloseStockTransferRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "CloseStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.close(transferMapper.toAction(request.getAction()),
                transferMapper.toReason(request.getReason()), currentAuthorization())),
            transferListener("CloseStockTransfer"));
    }

    @Override
    public void cancelStockTransfer(StockTransferActionRequest request, StreamObserver<StockTransfer> observer) {
        GrpcUnaryHandler.unary(log, "CancelStockTransfer", observer,
            () -> transferMapper.toResponse(transfers.cancel(transferMapper.toAction(request), currentAuthorization())),
            transferListener("CancelStockTransfer"));
    }

    private GrpcUnaryHandler.Listener<StockTransfer> transferListener(String operation) {
        return metrics.metricsListener(operation,
            response -> log.info("{}: number={}, status={}", operation, response.getNumber(), response.getStatus()));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }
}
