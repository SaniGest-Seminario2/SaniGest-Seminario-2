package com.sanigest.catalog.inventory.grpc;

import com.sanigest.catalog.inventory.mappers.InventoryGrpcMapper;
import com.sanigest.catalog.inventory.service.InventoryFacade;
import com.sanigest.catalog.metrics.CatalogOperationMetrics;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReleaseStockResponse;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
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

    private static String authorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }
}
