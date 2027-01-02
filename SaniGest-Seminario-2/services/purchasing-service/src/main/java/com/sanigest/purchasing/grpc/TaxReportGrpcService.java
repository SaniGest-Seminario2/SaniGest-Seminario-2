package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.PurchaseTaxReportServiceGrpc;
import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.TaxReportGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.utils.facade.Report606Facade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** gRPC entry layer of the purchase tax reports. The documents and the amounts are never logged. */
@Component
public class TaxReportGrpcService extends PurchaseTaxReportServiceGrpc.PurchaseTaxReportServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(TaxReportGrpcService.class);
    private static final String GET = "GetPurchases606";
    private static final String EXPORT = "ExportPurchases606";
    private static final String GET_IT1 = "GetPurchasesIt1";

    private final TaxReportGrpcMapper mapper;
    private final Report606Facade reports;
    private final PurchasingOperationMetrics metrics;

    public TaxReportGrpcService(TaxReportGrpcMapper mapper, Report606Facade reports, PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.reports = reports;
        this.metrics = metrics;
    }

    @Override
    public void getPurchases606(Purchases606Request request, StreamObserver<Purchases606Response> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> mapper.toResponse(
            reports.get(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(GET));
    }

    @Override
    public void exportPurchases606(Purchases606Request request, StreamObserver<Purchases606FileResponse> observer) {
        GrpcUnaryHandler.unary(log, EXPORT, observer, () -> mapper.toFile(
            reports.export(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(EXPORT));
    }

    @Override
    public void getPurchasesIt1(Purchases606Request request, StreamObserver<PurchasesIt1Response> observer) {
        GrpcUnaryHandler.unary(log, GET_IT1, observer, () -> mapper.toResponse(
            reports.getPurchasesIt1(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(GET_IT1));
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
