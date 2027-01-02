package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.SaleGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.SaleFacade;
import com.sanigest.contract.billing.v1.GetSaleRequest;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleServiceGrpc;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of sales (read-only). The interceptors already validated the JWT and the calling service;
 * here that JWT is forwarded to Company Service. The search text and amounts are never logged.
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
            () -> mapper.toListResponse(sales.list(mapper.toQuery(request), currentAuthorization(), mapper::toSummary)),
            metricsListener(LIST));
    }

    @Override
    public void getSale(GetSaleRequest request, StreamObserver<SaleResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var sale = sales.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()),
                currentAuthorization(),
                mapper::toSummary);
            return mapper.toResponse(sale);
        }, metricsListener(GET));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> metricsListener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        };
    }
}
