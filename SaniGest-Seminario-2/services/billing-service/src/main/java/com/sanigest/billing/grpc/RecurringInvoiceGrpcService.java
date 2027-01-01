package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.RecurringInvoiceGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.RecurringInvoiceFacade;
import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.CreateRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.GetRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.UpdateRecurringInvoiceRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of recurring invoices. The interceptors already validated the JWT and the calling service. Neither the request
 * nor the response is ever logged: they carry customer data and amounts.
 */
@Component
public class RecurringInvoiceGrpcService extends RecurringInvoiceServiceGrpc.RecurringInvoiceServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(RecurringInvoiceGrpcService.class);

    private final RecurringInvoiceGrpcMapper mapper;
    private final RecurringInvoiceFacade recurring;
    private final BillingOperationMetrics metrics;

    public RecurringInvoiceGrpcService(RecurringInvoiceGrpcMapper mapper, RecurringInvoiceFacade recurring, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.recurring = recurring;
        this.metrics = metrics;
    }

    @Override
    public void listRecurringInvoices(ListRecurringInvoicesRequest request, StreamObserver<ListRecurringInvoicesResponse> observer) {
        unary("ListRecurringInvoices", observer,
            () -> mapper.toListResponse(recurring.list(mapper.toQuery(request), currentAuthorization(),
                mapper::toSummary)));
    }

    @Override
    public void getRecurringInvoice(GetRecurringInvoiceRequest request, StreamObserver<RecurringInvoiceResponse> observer) {
        unary("GetRecurringInvoice", observer, () -> mapper.toResponse(recurring.get(companyId(request.getCompanyId()),
            mapper.toId(request.getRecurringInvoiceId()), currentAuthorization())));
    }

    @Override
    public void createRecurringInvoice(CreateRecurringInvoiceRequest request, StreamObserver<RecurringInvoiceResponse> observer) {
        unary("CreateRecurringInvoice", observer, () -> mapper.toResponse(recurring.create(mapper.toCommand(request.getRecurringInvoice()),
            mapper.toIdempotencyKey(request.getIdempotencyKey()), currentAuthorization())));
    }

    @Override
    public void updateRecurringInvoice(UpdateRecurringInvoiceRequest request, StreamObserver<RecurringInvoiceResponse> observer) {
        unary("UpdateRecurringInvoice", observer, () -> mapper.toResponse(recurring.update(mapper.toId(request.getRecurringInvoiceId()),
            request.getVersion(), mapper.toCommand(request.getRecurringInvoice()), currentAuthorization())));
    }

    @Override
    public void changeRecurringInvoiceStatus(ChangeRecurringInvoiceStatusRequest request, StreamObserver<RecurringInvoiceResponse> observer) {
        unary("ChangeRecurringInvoiceStatus", observer, () -> mapper.toResponse(recurring.changeStatus(
            companyId(request.getCompanyId()), mapper.toId(request.getRecurringInvoiceId()), request.getVersion(),
            mapper.toPaused(request), currentAuthorization())));
    }

    private static long companyId(long value) {
        if (value <= 0) throw CommonErrors.invalidCompanyId();
        return value;
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Supplier<T> call) {
        GrpcUnaryHandler.unary(log, operation, observer, call::get, new GrpcUnaryHandler.Listener<T>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        });
    }
}
