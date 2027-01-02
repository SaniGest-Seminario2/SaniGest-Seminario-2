package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.CreditNote;
import com.sanigest.contract.billing.v1.FiscalSequencesResponse;
import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.FindListPricesRequest;
import com.sanigest.contract.billing.v1.FindListPricesResponse;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.billing.v1.InvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.InvoiceUsageResponse;
import com.sanigest.contract.billing.v1.ListCreditNotesRequest;
import com.sanigest.contract.billing.v1.ListCreditNotesResponse;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.billing.v1.ResendCreditNoteRequest;
import com.sanigest.contract.billing.v1.ResendElectronicInvoiceRequest;
import com.sanigest.contract.billing.v1.ResendFiscalVoidRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the invoice gRPC contract (billing-service). The channel belongs to the caller; each call carries the
 * configured deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry. Creation is idempotent by {@code idempotency_key}: a <b>manual</b> retry with the same key after a
 * {@code DEADLINE_EXCEEDED} returns the invoice already created (without spending another NCF). Repeating an edit with the same
 * version gets {@code ALREADY_EXISTS}.
 */
public class InvoiceServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public InvoiceServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Read. {@code request} may carry search text: it is not logged here. */
    public void listInvoices(ListInvoicesRequest request, String authorization,
            StreamObserver<ListInvoicesResponse> observer) {
        authenticatedStub(authorization).listInvoices(request, observer);
    }

    /** Reads the record. */
    public void getInvoice(GetInvoiceRequest request, String authorization,
            StreamObserver<InvoiceResponse> observer) {
        authenticatedStub(authorization).getInvoice(request, observer);
    }

    /** What the customer's price lists say. */
    public void findListPrices(FindListPricesRequest request, String authorization, StreamObserver<FindListPricesResponse> observer) {
        authenticatedStub(authorization).findListPrices(request, observer);
    }

    /** Reads the plan usage. */
    public void getInvoiceUsage(GetInvoiceUsageRequest request, String authorization,
            StreamObserver<InvoiceUsageResponse> observer) {
        authenticatedStub(authorization).getInvoiceUsage(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void createInvoice(CreateInvoiceRequest request, String authorization,
            StreamObserver<InvoiceResponse> observer) {
        authenticatedStub(authorization).createInvoice(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void updateInvoice(UpdateInvoiceRequest request, String authorization,
            StreamObserver<InvoiceResponse> observer) {
        authenticatedStub(authorization).updateInvoice(request, observer);
    }

    /** Write: it is never retried automatically (it would spend another e-NCF). */
    public void resendElectronicInvoice(ResendElectronicInvoiceRequest request, String authorization,
            StreamObserver<InvoiceResponse> observer) {
        authenticatedStub(authorization).resendElectronicInvoice(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void createCreditNote(CreateCreditNoteRequest request, String authorization,
            StreamObserver<CreditNote> observer) {
        authenticatedStub(authorization).createCreditNote(request, observer);
    }

    /** Reads an invoice's credit notes. */
    public void listCreditNotes(ListCreditNotesRequest request, String authorization,
            StreamObserver<ListCreditNotesResponse> observer) {
        authenticatedStub(authorization).listCreditNotes(request, observer);
    }

    /** Write: it is never retried automatically (it would spend another e-NCF). */
    public void resendCreditNote(ResendCreditNoteRequest request, String authorization,
            StreamObserver<CreditNote> observer) {
        authenticatedStub(authorization).resendCreditNote(request, observer);
    }

    /** Reads the receipt ranges. */
    public void getFiscalSequences(GetFiscalSequencesRequest request, String authorization,
            StreamObserver<FiscalSequencesResponse> observer) {
        authenticatedStub(authorization).getFiscalSequences(request, observer);
    }

    public void voidFiscalRange(VoidFiscalRangeRequest request, String authorization,
            StreamObserver<FiscalSequencesResponse> observer) {
        authenticatedStub(authorization).voidFiscalRange(request, observer);
    }

    public void resendFiscalVoid(ResendFiscalVoidRequest request, String authorization,
            StreamObserver<FiscalSequencesResponse> observer) {
        authenticatedStub(authorization).resendFiscalVoid(request, observer);
    }

    public void setFiscalSequence(SetFiscalSequenceRequest request, String authorization,
            StreamObserver<FiscalSequencesResponse> observer) {
        authenticatedStub(authorization).setFiscalSequence(request, observer);
    }

    public void setElectronicSimulation(SetElectronicSimulationRequest request, String authorization,
            StreamObserver<FiscalSequencesResponse> observer) {
        authenticatedStub(authorization).setElectronicSimulation(request, observer);
    }

    private InvoiceServiceGrpc.InvoiceServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(InvoiceServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
