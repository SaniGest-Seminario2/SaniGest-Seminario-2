package com.sanigest.billing.grpc;

import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.CreditNote;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.ListCreditNotesRequest;
import com.sanigest.contract.billing.v1.ListCreditNotesResponse;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.InvoiceUsageResponse;
import com.sanigest.contract.billing.v1.ResendCreditNoteRequest;
import com.sanigest.contract.billing.v1.ResendElectronicInvoiceRequest;
import com.sanigest.contract.billing.v1.ResendFiscalVoidRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.billing.mappers.CreditNoteGrpcMapper;
import com.sanigest.billing.mappers.InvoiceGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.service.CreditNoteFacade;
import com.sanigest.billing.service.ElectronicInvoiceService;
import com.sanigest.billing.service.FiscalSequenceFacade;
import com.sanigest.billing.service.InvoiceFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of invoices. {@code GrpcAuthenticationInterceptor} already validated the JWT and
 * {@code ServiceAuthenticationInterceptor} the calling service; here that same JWT is forwarded to User, Company,
 * Customer and Catalog Service.
 * <p>
 * The request contains fiscal data (NCF, customer's document, amounts, notes): neither it nor its
 * {@code toString()} is ever logged. Only IDs, codes and duration.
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
    private static final String CREATE_NOTE = "CreateCreditNote";
    private static final String LIST_NOTES = "ListCreditNotes";
    private static final String RESEND_NOTE = "ResendCreditNote";
    private static final String SEQUENCES = "GetFiscalSequences";
    private static final String SET_SEQUENCE = "SetFiscalSequence";
    private static final String VOID_RANGE = "VoidFiscalRange";
    private static final String RESEND_VOID = "ResendFiscalVoid";
    private static final String SIMULATE = "SetElectronicSimulation";

    private final InvoiceGrpcMapper mapper;
    private final InvoiceFacade invoices;
    private final BillingOperationMetrics metrics;
    private final ElectronicInvoiceService electronic;
    private final FiscalSequenceFacade sequences;
    private final CreditNoteFacade creditNotes;
    private final CreditNoteGrpcMapper creditNoteMapper;

    public InvoiceGrpcService(InvoiceGrpcMapper mapper, InvoiceFacade invoices,
            BillingOperationMetrics metrics, ElectronicInvoiceService electronic, FiscalSequenceFacade sequences,
            CreditNoteFacade creditNotes, CreditNoteGrpcMapper creditNoteMapper) {
        this.mapper = mapper;
        this.invoices = invoices;
        this.metrics = metrics;
        this.electronic = electronic;
        this.sequences = sequences;
        this.creditNotes = creditNotes;
        this.creditNoteMapper = creditNoteMapper;
    }

    /** The response is emitted after the commit (or it is the invoice already created with the same key). */
    @Override
    public void createInvoice(CreateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            var invoice = invoices.create(command, bearer());
            return mapper.toResponse(invoice, electronic.findOne(invoice.getId()));
        }, listener(CREATE, true));
    }

    /** The search text is not logged. */
    @Override
    public void listInvoices(ListInvoicesRequest request, StreamObserver<ListInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            var page = invoices.list(query, bearer(), mapper::toSummary);
            var ids = page.page().items().stream().map(i -> UUID.fromString(i.getId())).toList();
            return mapper.withElectronicStatus(mapper.toListResponse(page), electronic.find(ids));
        }, listener(LIST, false));
    }

    /** Full record, with the version that editing requires. */
    @Override
    public void getInvoice(GetInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var invoice = invoices.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()),
                bearer());
            return mapper.toResponse(invoice, electronic.findOne(invoice.getId()));
        }, listener(GET, false));
    }

    /** The response is emitted after the commit. */
    @Override
    public void updateInvoice(UpdateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            var invoice = invoices.update(command, bearer());
            return mapper.toResponse(invoice, electronic.findOne(invoice.getId()));
        }, listener(UPDATE, true));
    }

    /** Invoices issued this month and those the plan includes. */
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

    /** It spends another e-NCF: the client does not retry it on its own. The response is emitted after the commit. */
    @Override
    public void resendElectronicInvoice(ResendElectronicInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
        GrpcUnaryHandler.unary(log, RESEND, observer, () -> {
            requireCompany(request.getCompanyId());
            var invoice = invoices.resend(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()), bearer());
            return mapper.toResponse(invoice, electronic.findOne(invoice.getId()));
        }, listener(RESEND, true));
    }

    /** It spends an NCF: the client does not retry it on its own. The response is emitted after the commit. */
    @Override
    public void createCreditNote(CreateCreditNoteRequest request, StreamObserver<CreditNote> observer) {
        GrpcUnaryHandler.unary(log, CREATE_NOTE, observer, () -> {
            var note = creditNotes.create(creditNoteMapper.toCommand(request), bearer());
            return creditNoteMapper.toResponse(note, electronic.findOne(note.getId()));
        }, listener(CREATE_NOTE, true));
    }

    @Override
    public void listCreditNotes(ListCreditNotesRequest request, StreamObserver<ListCreditNotesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST_NOTES, observer, () -> {
            requireCompany(request.getCompanyId());
            var notes = creditNotes.list(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()), bearer());
            var sent = electronic.find(notes.stream().map(com.sanigest.billing.entity.CreditNote::getId).toList());
            return ListCreditNotesResponse.newBuilder().addAllCreditNotes(notes.stream()
                .map(n -> creditNoteMapper.toResponse(n, sent.get(n.getId()))).toList()).build();
        }, listener(LIST_NOTES, false));
    }

    @Override
    public void resendCreditNote(ResendCreditNoteRequest request, StreamObserver<CreditNote> observer) {
        GrpcUnaryHandler.unary(log, RESEND_NOTE, observer, () -> {
            requireCompany(request.getCompanyId());
            var note = creditNotes.resend(request.getCompanyId(),
                creditNoteMapper.toCreditNoteId(request.getCreditNoteId()), bearer());
            return creditNoteMapper.toResponse(note, electronic.findOne(note.getId()));
        }, listener(RESEND_NOTE, true));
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
    public void voidFiscalRange(VoidFiscalRangeRequest request, StreamObserver<FiscalSequencesResponse> observer) {
        GrpcUnaryHandler.unary(log, VOID_RANGE, observer, () -> {
            requireCompany(request.getCompanyId());
            return mapper.toResponse(sequences.voidRange(request.getCompanyId(), request.getSeries(), request.getFrom(),
                request.getTo(), request.getReason(), request.getDgiiType(), bearer()));
        }, listener(VOID_RANGE, false));
    }

    @Override
    public void resendFiscalVoid(ResendFiscalVoidRequest request, StreamObserver<FiscalSequencesResponse> observer) {
        GrpcUnaryHandler.unary(log, RESEND_VOID, observer, () -> {
            requireCompany(request.getCompanyId());
            return mapper.toResponse(sequences.resendVoid(request.getCompanyId(), mapper.toVoidId(request.getVoidId()), bearer()));
        }, listener(RESEND_VOID, false));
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
                } else if (write && response instanceof CreditNote note) {
                    log.info("{}: creditNoteId={}, invoiceId={}", operation, note.getId(), note.getInvoiceId());
                }
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
