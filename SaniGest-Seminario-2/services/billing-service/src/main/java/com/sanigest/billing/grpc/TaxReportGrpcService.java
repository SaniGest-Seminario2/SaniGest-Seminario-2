package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.TaxReportGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.service.SalesTaxReportFacade;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SalesTaxReportServiceGrpc;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Capa de entrada gRPC de los reportes fiscales de ventas. Los documentos y los importes nunca se registran. */
@Component
public class TaxReportGrpcService extends SalesTaxReportServiceGrpc.SalesTaxReportServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(TaxReportGrpcService.class);
    private static final String GET_607 = "GetSales607";
    private static final String EXPORT_607 = "ExportSales607";
    private static final String GET_608 = "GetVoided608";
    private static final String EXPORT_608 = "ExportVoided608";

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
            reports.sales(mapper.companyId(request), mapper.month(request), bearer())), listener(GET_607));
    }

    @Override
    public void exportSales607(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_607, observer, () -> mapper.toResponse(
            reports.exportSales(mapper.companyId(request), mapper.month(request), bearer())), listener(EXPORT_607));
    }

    @Override
    public void getVoided608(SalesTaxReportRequest request, StreamObserver<Voided608Response> observer) {
        GrpcUnaryHandler.unary(log, GET_608, observer, () -> mapper.toResponse(
            reports.voided(mapper.companyId(request), mapper.month(request), bearer())), listener(GET_608));
    }

    @Override
    public void exportVoided608(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
        GrpcUnaryHandler.unary(log, EXPORT_608, observer, () -> mapper.toResponse(
            reports.exportVoided(mapper.companyId(request), mapper.month(request), bearer())), listener(EXPORT_608));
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
