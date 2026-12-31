package com.sanigest.catalog.inventory.grpc;

import com.sanigest.catalog.inventory.mappers.InventoryGrpcMapper;
import com.sanigest.catalog.inventory.service.InventoryFacade;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.ExportKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexResponse;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.KardexExport;
import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ListWarehousesRequest;
import com.sanigest.contract.catalog.v1.ListWarehousesResponse;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReleaseStockResponse;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.RevalueStockRequest;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockLevel;
import com.sanigest.contract.catalog.v1.StockRevaluationResponse;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
import com.sanigest.contract.catalog.v1.Warehouse;
import com.sanigest.errors.GrpcUnaryHandler;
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
    private static final String UPDATE_LEVEL = "UpdateStockLevel";
    private static final String KARDEX = "GetKardex";
    private static final String EXPORT_KARDEX = "ExportKardex";
    private static final String REVALUE = "RevalueStock";

    private final InventoryGrpcMapper mapper;
    private final InventoryFacade inventory;
    private final CatalogOperationMetrics metrics;

    public InventoryGrpcService(InventoryGrpcMapper mapper, InventoryFacade inventory, CatalogOperationMetrics metrics) {
        this.mapper = mapper;
        this.inventory = inventory;
        this.metrics = metrics;
    }

    @Override
    public void listStockMovements(ListStockMovementsRequest request,
            StreamObserver<ListStockMovementsResponse> observer) {
        GrpcUnaryHandler.unary(log, MOVEMENTS, observer,
            () -> mapper.toMovementsResponse(inventory.movements(mapper.toQuery(request), authorization())),
            metrics.listener(MOVEMENTS, response -> {}));
    }

    @Override
    public void adjustStock(AdjustStockRequest request, StreamObserver<StockAdjustmentResponse> observer) {
        GrpcUnaryHandler.unary(log, ADJUST, observer,
            () -> mapper.toResponse(inventory.adjust(mapper.toCommand(request), authorization())),
            metrics.listener(ADJUST, response -> log.info("AdjustStock: companyId={}, number={}, counted={}, changed={}",
                request.getCompanyId(), response.getNumber(), response.getCountedProducts(),
                response.getChangedProducts())));
    }

    @Override
    public void reserveStock(ReserveStockRequest request, StreamObserver<ReserveStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RESERVE, observer,
            () -> mapper.toResponse(inventory.reserve(mapper.toReservation(request), authorization())),
            metrics.listener(RESERVE, response -> {}));
    }

    @Override
    public void releaseStock(ReleaseStockRequest request, StreamObserver<ReleaseStockResponse> observer) {
        GrpcUnaryHandler.unary(log, RELEASE, observer, () -> {
            inventory.release(InventoryGrpcMapper.companyId(request.getCompanyId()),
                mapper.toReservationId(request.getReservationId()), authorization());
            return ReleaseStockResponse.getDefaultInstance();
        }, metrics.listener(RELEASE, response -> {}));
    }

    @Override
    public void listWarehouses(ListWarehousesRequest request, StreamObserver<ListWarehousesResponse> observer) {
        GrpcUnaryHandler.unary(log, WAREHOUSES, observer, () -> ListWarehousesResponse.newBuilder()
            .addAllWarehouses(inventory.warehouses(InventoryGrpcMapper.companyId(request.getCompanyId()), authorization())
                .stream().map(mapper::toResponse).toList()).build(),
            metrics.listener(WAREHOUSES, response -> {}));
    }

    @Override
    public void getWarehouse(GetWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, GET_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.warehouse(InventoryGrpcMapper.companyId(request.getCompanyId()),
                mapper.toWarehouseId(request), authorization())),
            metrics.listener(GET_WAREHOUSE, response -> {}));
    }

    @Override
    public void createWarehouse(CreateWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, CREATE_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.createWarehouse(mapper.toCommand(request), authorization())),
            metrics.listener(CREATE_WAREHOUSE, response ->
                log.info("CreateWarehouse: companyId={}, warehouseId={}", response.getCompanyId(), response.getId())));
    }

    @Override
    public void updateWarehouse(UpdateWarehouseRequest request, StreamObserver<Warehouse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_WAREHOUSE, observer,
            () -> mapper.toResponse(inventory.updateWarehouse(mapper.toWarehouseId(request.getWarehouseId()),
                mapper.toCommand(request), request.getVersion(), authorization())),
            metrics.listener(UPDATE_WAREHOUSE, response ->
                log.info("UpdateWarehouse: companyId={}, warehouseId={}, active={}, default={}", response.getCompanyId(),
                    response.getId(), response.getActive(), response.getIsDefault())));
    }

    @Override
    public void listStockLevels(ListStockLevelsRequest request, StreamObserver<ListStockLevelsResponse> observer) {
        GrpcUnaryHandler.unary(log, LEVELS, observer,
            () -> mapper.toLevelsResponse(inventory.levels(mapper.toQuery(request), authorization())),
            metrics.listener(LEVELS, response -> {}));
    }

    @Override
    public void updateStockLevel(UpdateStockLevelRequest request, StreamObserver<StockLevel> observer) {
        GrpcUnaryHandler.unary(log, UPDATE_LEVEL, observer,
            () -> mapper.toResponse(inventory.updateLevel(mapper.toSettings(request),
                mapper.toWarehouseId(request.getWarehouseId()), request.getVersion(), authorization())),
            metrics.listener(UPDATE_LEVEL, response -> {}));
    }

    @Override
    public void getKardex(GetKardexRequest request, StreamObserver<GetKardexResponse> observer) {
        GrpcUnaryHandler.unary(log, KARDEX, observer,
            () -> mapper.toResponse(inventory.kardex(mapper.toQuery(request), authorization())),
            metrics.listener(KARDEX, response -> {}));
    }

    @Override
    public void exportKardex(ExportKardexRequest request, StreamObserver<KardexExport> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_KARDEX, observer, () -> {
            String language = mapper.toLanguage(request);
            return mapper.toExport(inventory.exportKardex(mapper.toQuery(request.getFilter()), authorization()), language);
        }, metrics.listener(EXPORT_KARDEX, response -> {}));
    }

    @Override
    public void revalueStock(RevalueStockRequest request, StreamObserver<StockRevaluationResponse> observer) {
        GrpcUnaryHandler.unary(log, REVALUE, observer,
            () -> mapper.toResponse(inventory.revalue(mapper.toCommand(request), authorization())),
            metrics.listener(REVALUE, response -> log.info("RevalueStock: companyId={}, number={}", request.getCompanyId(),
                response.getNumber())));
    }

    private static String authorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }
}
