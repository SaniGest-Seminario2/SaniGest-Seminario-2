package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.GetReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceServiceGrpc;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulateReceivedInvoiceRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.ReceivedInvoiceGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.utils.facade.ReceivedInvoiceFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** gRPC entry layer of the received electronic invoices. The fiscal data and the search are never logged. */
@Component
public class ReceivedInvoiceGrpcService extends ReceivedInvoiceServiceGrpc.ReceivedInvoiceServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ReceivedInvoiceGrpcService.class);
    private static final String LIST = "ListReceivedInvoices";
    private static final String GET = "GetReceivedInvoice";
    private static final String RESPOND = "RespondReceivedInvoice";
    private static final String SIMULATE = "SimulateReceivedInvoice";

    private final ReceivedInvoiceGrpcMapper mapper;
    private final ReceivedInvoiceFacade invoices;
    private final PurchasingOperationMetrics metrics;

    public ReceivedInvoiceGrpcService(ReceivedInvoiceGrpcMapper mapper, ReceivedInvoiceFacade invoices,
            PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.invoices = invoices;
        this.metrics = metrics;
    }

    @Override
    public void listReceivedInvoices(ListReceivedInvoicesRequest request,
            StreamObserver<ListReceivedInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> mapper.toListResponse(
            invoices.list(mapper.toQuery(request), currentAuthorization(), mapper::toSummary),
            invoices.getReceptionMode()), metricsListener(LIST));
    }

    @Override
    public void getReceivedInvoice(GetReceivedInvoiceRequest request, StreamObserver<ReceivedInvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> mapper.toResponse(invoices.get(request.getCompanyId(),
            mapper.toId(request.getCompanyId(), request.getId()), currentAuthorization())), metricsListener(GET));
    }

    @Override
    public void respondReceivedInvoice(RespondReceivedInvoiceRequest request,
            StreamObserver<ReceivedInvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, RESPOND, observer, () -> {
            var id = mapper.toId(request.getCompanyId(), request.getId());
            var view = invoices.respond(request.getCompanyId(), id, mapper.toRejection(request),
                currentAuthorization());
            log.info("{}: companyId={}, id={}, status={}", RESPOND, request.getCompanyId(), id, view.invoice().getStatus());
            return mapper.toResponse(view);
        }, metricsListener(RESPOND));
    }

    @Override
    public void simulateReceivedInvoice(SimulateReceivedInvoiceRequest request,
            StreamObserver<ReceivedInvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, SIMULATE, observer, () -> {
            var supplierId = mapper.toSupplierId(request);
            var kind = mapper.toKind(request);
            return mapper.toResponse(invoices.simulate(request.getCompanyId(), supplierId, kind,
                currentAuthorization()));
        }, metricsListener(SIMULATE));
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
