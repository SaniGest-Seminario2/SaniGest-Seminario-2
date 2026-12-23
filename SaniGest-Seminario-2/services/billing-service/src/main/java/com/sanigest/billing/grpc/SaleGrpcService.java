package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.SaleGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.service.SaleFacade;
import com.sanigest.contract.billing.v1.GetSaleRequest;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleServiceGrpc;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC de ventas (solo lectura). El JWT y el servicio llamante ya fueron validados por los
 * interceptores; aquí se reenvía ese JWT a Company Service. El texto de búsqueda e importes nunca se registran.
 */
@Component
public class SaleGrpcService extends SaleServiceGrpc.SaleServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(SaleGrpcService.class);
    private static final String LIST = "ListSales";
    private static final String GET = "GetSale";

    private final SaleGrpcMapper mapper;
    private final SaleFacade sales;
    private final BillingOperationMetrics metrics;

    public SaleGrpcService(SaleGrpcMapper mapper, SaleFacade sales, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.sales = sales;
        this.metrics = metrics;
    }

    @Override
    public void listSales(ListSalesRequest request, StreamObserver<ListSalesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(sales.list(mapper.toQuery(request), bearer(), mapper::toSummary)),
            listener(LIST));
    }

    @Override
    public void getSale(GetSaleRequest request, StreamObserver<SaleResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var sale = sales.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()), bearer(),
                mapper::toSummary);
            return mapper.toResponse(sale);
        }, listener(GET));
    }

    private static String bearer() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> listener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(T response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
