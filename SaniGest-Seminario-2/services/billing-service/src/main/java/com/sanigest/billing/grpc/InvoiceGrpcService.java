package com.sanigest.billing.grpc;

import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.InvoiceUsageResponse;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.billing.mappers.InvoiceGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.service.InvoiceFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC de facturas. El JWT ya fue validado por {@code GrpcAuthenticationInterceptor} y el servicio
 * llamante por {@code ServiceAuthenticationInterceptor}; aquí se reenvía ese mismo JWT a User, Company, Customer y
 * Catalog Service.
 * <p>
 * La solicitud contiene datos fiscales (NCF, documento del cliente, importes, notas): nunca se registra ni su
 * {@code toString()}. Solo IDs, códigos y duración.
 */
@Component
public class InvoiceGrpcService extends InvoiceServiceGrpc.InvoiceServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(InvoiceGrpcService.class);
    private static final String CREATE = "CreateInvoice";
    private static final String LIST = "ListInvoices";
    private static final String GET = "GetInvoice";
    private static final String UPDATE = "UpdateInvoice";
    private static final String USAGE = "GetInvoiceUsage";

    private final InvoiceGrpcMapper mapper;
    private final InvoiceFacade invoices;
    private final BillingOperationMetrics metrics;

    public InvoiceGrpcService(InvoiceGrpcMapper mapper, InvoiceFacade invoices,
            BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.invoices = invoices;
        this.metrics = metrics;
    }

    /** La respuesta se emite después del commit (o es la factura ya creada con la misma clave). */
    @Override
    public void createInvoice(CreateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(invoices.create(command, bearer()));
        }, listener(CREATE, true));
    }

    /** El texto de búsqueda no se registra. */
    @Override
    public void listInvoices(ListInvoicesRequest request, StreamObserver<ListInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(invoices.list(query, bearer(), mapper::toSummary));
        }, listener(LIST, false));
    }

    /** Ficha completa, con la versión que exige la edición. */
    @Override
    public void getInvoice(GetInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var invoice = invoices.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()),
                bearer());
            return mapper.toResponse(invoice);
        }, listener(GET, false));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void updateInvoice(UpdateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(invoices.update(command, bearer()));
        }, listener(UPDATE, true));
    }

    /** Facturas emitidas este mes y las que incluye el plan. */
    @Override
    public void getInvoiceUsage(GetInvoiceUsageRequest request, StreamObserver<InvoiceUsageResponse> observer) {
        GrpcUnaryHandler.unary(log, USAGE, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var usage = invoices.usage(request.getCompanyId(), bearer());
            return InvoiceUsageResponse.newBuilder().setUsed(usage.used()).setMax(usage.max()).build();
        }, listener(USAGE, false));
    }

    private static String bearer() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> listener(String operation, boolean write) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(T response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
                if (write && response instanceof InvoiceResponse invoice) {
                    log.info("{}: companyId={}, invoiceId={}, status={}", operation,
                        invoice.getCompanyId(), invoice.getId(), invoice.getStatus());
                }
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
