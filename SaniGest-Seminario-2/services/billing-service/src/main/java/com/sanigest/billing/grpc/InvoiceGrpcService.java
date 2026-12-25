package com.sanigest.billing.grpc;

import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.InvoiceUsageResponse;
import com.sanigest.contract.billing.v1.ResendElectronicInvoiceRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.billing.mappers.InvoiceGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.service.ElectronicInvoiceService;
import com.sanigest.billing.service.FiscalSequenceFacade;
import com.sanigest.billing.service.InvoiceFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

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
    private static final String RESEND = "ResendElectronicInvoice";
    private static final String SEQUENCES = "GetFiscalSequences";
    private static final String SET_SEQUENCE = "SetFiscalSequence";
    private static final String SIMULATE = "SetElectronicSimulation";

    private final InvoiceGrpcMapper mapper;
    private final InvoiceFacade invoices;
    private final BillingOperationMetrics metrics;
    private final ElectronicInvoiceService electronic;
    private final FiscalSequenceFacade sequences;

    public InvoiceGrpcService(InvoiceGrpcMapper mapper, InvoiceFacade invoices,
            BillingOperationMetrics metrics, ElectronicInvoiceService electronic, FiscalSequenceFacade sequences) {
        this.mapper = mapper;
        this.invoices = invoices;
        this.metrics = metrics;
        this.electronic = electronic;
        this.sequences = sequences;
    }

    /** La respuesta se emite después del commit (o es la factura ya creada con la misma clave). */
    @Override
    public void createInvoice(CreateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            return response(invoices.create(command, bearer()));
        }, listener(CREATE, true));
    }

    /** El texto de búsqueda no se registra. */
    @Override
    public void listInvoices(ListInvoicesRequest request, StreamObserver<ListInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            var page = invoices.list(query, bearer(), mapper::toSummary);
            var ids = page.page().items().stream().map(i -> UUID.fromString(i.getId())).toList();
            return mapper.withElectronicStatus(mapper.toListResponse(page), electronic.find(ids));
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
            return response(invoice);
        }, listener(GET, false));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void updateInvoice(UpdateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            return response(invoices.update(command, bearer()));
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

    /** Gasta otro e-NCF: el cliente no la reintenta sola. La respuesta se emite después del commit. */
    @Override
    public void resendElectronicInvoice(ResendElectronicInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, RESEND, observer, () -> {
            requireCompany(request.getCompanyId());
            return response(invoices.resend(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()), bearer()));
        }, listener(RESEND, true));
    }

    @Override
    public void getFiscalSequences(GetFiscalSequencesRequest request, StreamObserver<FiscalSequencesResponse> observer) {
        GrpcUnaryHandler.unary(log, SEQUENCES, observer, () -> {
            requireCompany(request.getCompanyId());
            return mapper.toResponse(sequences.get(request.getCompanyId(), bearer()));
        }, listener(SEQUENCES, false));
    }

    @Override
    public void setFiscalSequence(SetFiscalSequenceRequest request, StreamObserver<FiscalSequencesResponse> observer) {
        GrpcUnaryHandler.unary(log, SET_SEQUENCE, observer, () -> {
            requireCompany(request.getCompanyId());
            return mapper.toResponse(sequences.set(request.getCompanyId(), request.getSeries(), request.getFrom(),
                request.getTo(), mapper.toExpiresOn(request.getExpiresOn()), bearer()));
        }, listener(SET_SEQUENCE, false));
    }

    @Override
    public void setElectronicSimulation(SetElectronicSimulationRequest request,
            StreamObserver<FiscalSequencesResponse> observer) {
        GrpcUnaryHandler.unary(log, SIMULATE, observer, () -> {
            requireCompany(request.getCompanyId());
            return mapper.toResponse(sequences.simulate(request.getCompanyId(),
                mapper.toSimulatedResult(request.getResult()), bearer()));
        }, listener(SIMULATE, false));
    }

    private InvoiceResponse response(Invoice invoice) {
        return mapper.toResponse(invoice, electronic.find(List.of(invoice.getId())).get(invoice.getId()));
    }

    private static void requireCompany(long companyId) {
        if (companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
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
