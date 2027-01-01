package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.TaxReportGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.SalesTaxReportFacade;
import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SalesTaxReportServiceGrpc;
import com.sanigest.contract.billing.v1.SaveIt1DraftRequest;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** gRPC entry layer of the sales tax reports. The documents and the amounts are never logged. */
@Component
public class TaxReportGrpcService extends SalesTaxReportServiceGrpc.SalesTaxReportServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(TaxReportGrpcService.class);
    private static final String GET_607 = "GetSales607";
    private static final String EXPORT_607 = "ExportSales607";
    private static final String GET_608 = "GetVoided608";
    private static final String EXPORT_608 = "ExportVoided608";
    private static final String GET_IT1 = "GetSalesIt1";
    private static final String SAVE_IT1 = "SaveIt1Draft";

    private final TaxReportGrpcMapper mapper;
    private final SalesTaxReportFacade reports;
    private final BillingOperationMetrics metrics;

    public TaxReportGrpcService(TaxReportGrpcMapper mapper, SalesTaxReportFacade reports, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.reports = reports;
        this.metrics = metrics;
    }

    @Override
    public void getSales607(SalesTaxReportRequest request, StreamObserver<Sales607Response> observer) {
        GrpcUnaryHandler.unary(log, GET_607, observer, () -> mapper.toResponse(
            reports.getSalesReport(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(GET_607));
    }

    @Override
    public void exportSales607(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_607, observer, () -> mapper.toResponse(
            reports.exportSales(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(EXPORT_607));
    }

    @Override
    public void getVoided608(SalesTaxReportRequest request, StreamObserver<Voided608Response> observer) {
        GrpcUnaryHandler.unary(log, GET_608, observer, () -> mapper.toResponse(
            reports.getVoidedReport(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(GET_608));
    }

    @Override
    public void exportVoided608(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_608, observer, () -> mapper.toResponse(
            reports.exportVoided(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(EXPORT_608));
    }

    @Override
    public void getSalesIt1(SalesTaxReportRequest request, StreamObserver<SalesIt1Response> observer) {
        GrpcUnaryHandler.unary(log, GET_IT1, observer, () -> mapper.toResponse(
            reports.getSalesIt1(mapper.companyId(request), mapper.parseMonth(request), currentAuthorization())),
            metricsListener(GET_IT1));
    }

    @Override
    public void saveIt1Draft(SaveIt1DraftRequest request, StreamObserver<It1Draft> observer) {
        GrpcUnaryHandler.unary(log, SAVE_IT1, observer, () -> mapper.toDraft(reports.saveIt1(
            mapper.companyId(request.getCompanyId()), mapper.parseMonth(request.getMonth()),
            mapper.toEntries(request.getDraft()),
            currentAuthorization())), metricsListener(SAVE_IT1));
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
