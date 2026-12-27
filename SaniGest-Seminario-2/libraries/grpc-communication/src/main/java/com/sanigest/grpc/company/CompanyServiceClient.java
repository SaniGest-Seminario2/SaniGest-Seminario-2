package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.*;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de empresas. El canal pertenece al llamador y se reutiliza en cada
 * llamada; cada llamada lleva el deadline configurado y el header {@code authorization} del usuario.
 * <p>
 * No reintenta: las operaciones son escrituras. Un {@code DEADLINE_EXCEEDED} o {@code UNAVAILABLE} no garantiza
 * que el servidor no haya confirmado la operación.
 */
public class CompanyServiceClient {
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final GrpcClient client;
    private final Duration timeout;

    public CompanyServiceClient(GrpcClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
    }

    public void createCompany(CreateCompanyRequest request, String authorization, StreamObserver<CompanyResponse> observer) {
        authenticatedStub(authorization).createCompany(request, observer);
    }

    /**
     * Invoca {@code CreateInvitation} de forma asíncrona. El resultado (o el error gRPC) llega por {@code observer}.
     */
    public void createInvitation(CreateInvitationRequest request, String authorization,
            StreamObserver<CompanyInvitationResponse> observer) {
        authenticatedStub(authorization).createInvitation(request, observer);
    }

    /**
     * Invoca {@code AcceptInvitation} de forma asíncrona con el JWT del <b>destinatario</b>.
     * <p>
     * {@code request} contiene el token de invitación: este cliente no lo registra ni lo transforma. No reintenta:
     * un {@code DEADLINE_EXCEEDED}, {@code UNAVAILABLE} o una cancelación no garantizan que la transacción se haya
     * revertido; repetir la misma solicitud es seguro porque Company Service la trata de forma idempotente para el
     * mismo destinatario.
     */
    public void acceptInvitation(AcceptInvitationRequest request, String authorization,
            StreamObserver<AcceptInvitationResponse> observer) {
        authenticatedStub(authorization).acceptInvitation(request, observer);
    }

    // ---- Consultas (lectura): idempotentes, pero tampoco se reintentan aquí; el llamador decide. ----

    public void getCompany(GetCompanyRequest request, String authorization, StreamObserver<CompanyResponse> observer) {
        authenticatedStub(authorization).getCompany(request, observer);
    }

    /**
     * Ficha de la empresa, variante bloqueante (Purchasing Service, por el RNC del 606). Exige {@code COMPANY_READ}.
     *
     * @throws io.grpc.StatusRuntimeException con el código devuelto o generado por gRPC
     */
    public CompanyResponse getCompanyBlocking(GetCompanyRequest request, String authorization) {
        return GrpcClient.withTimeout(CompanyServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getCompany(request);
    }

    public void listMyCompanies(ListMyCompaniesRequest request, String authorization,
            StreamObserver<ListMyCompaniesResponse> observer) {
        authenticatedStub(authorization).listMyCompanies(request, observer);
    }

    public void getMyMembership(GetMyMembershipRequest request, String authorization,
            StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).getMyMembership(request, observer);
    }

    public void getMyPermissions(GetMyPermissionsRequest request, String authorization,
            StreamObserver<EffectivePermissionsResponse> observer) {
        authenticatedStub(authorization).getMyPermissions(request, observer);
    }

    /**
     * Autorización distribuida, variante bloqueante para servicios con modelo de hilos bloqueante. Fail-closed: un
     * error ({@code UNAVAILABLE}, {@code DEADLINE_EXCEEDED}...) se propaga como excepción y el llamador debe tratarlo
     * como denegación, nunca como permiso concedido.
     *
     * @throws io.grpc.StatusRuntimeException con el código devuelto o generado por gRPC
     */
    public CheckPermissionsResponse checkPermissions(CheckPermissionsRequest request, String authorization) {
        return GrpcClient.withTimeout(CompanyServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .checkPermissions(request);
    }

    /**
     * Remitente de las facturas (Billing Service), variante bloqueante. Delegada: exige el JWT del usuario.
     *
     * @throws io.grpc.StatusRuntimeException con el código devuelto o generado por gRPC
     */
    public InvoiceSenderResponse getInvoiceSender(GetInvoiceSenderRequest request, String authorization) {
        return GrpcClient.withTimeout(CompanyServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getInvoiceSender(request);
    }

    public void getInvoiceSender(GetInvoiceSenderRequest request, String authorization,
            StreamObserver<InvoiceSenderResponse> observer) {
        authenticatedStub(authorization).getInvoiceSender(request, observer);
    }

    public void checkPermissions(CheckPermissionsRequest request, String authorization,
            StreamObserver<CheckPermissionsResponse> observer) {
        authenticatedStub(authorization).checkPermissions(request, observer);
    }

    public void listInvitations(ListInvitationsRequest request, String authorization,
            StreamObserver<ListInvitationsResponse> observer) {
        authenticatedStub(authorization).listInvitations(request, observer);
    }

    public void getInvitation(GetInvitationRequest request, String authorization,
            StreamObserver<CompanyInvitationResponse> observer) {
        authenticatedStub(authorization).getInvitation(request, observer);
    }

    public void listMyInvitations(ListMyInvitationsRequest request, String authorization,
            StreamObserver<ListMyInvitationsResponse> observer) {
        authenticatedStub(authorization).listMyInvitations(request, observer);
    }

    public void listMembers(ListMembersRequest request, String authorization,
            StreamObserver<ListMembersResponse> observer) {
        authenticatedStub(authorization).listMembers(request, observer);
    }

    public void getMember(GetMemberRequest request, String authorization, StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).getMember(request, observer);
    }

    public void getCompanySettings(GetCompanySettingsRequest request, String authorization,
            StreamObserver<CompanySettingsResponse> observer) {
        authenticatedStub(authorization).getCompanySettings(request, observer);
    }

    // ---- Escrituras: nunca se reintentan automáticamente (un deadline no garantiza que no se confirmaran). ----

    public void revokeInvitation(RevokeInvitationRequest request, String authorization,
            StreamObserver<CompanyInvitationResponse> observer) {
        authenticatedStub(authorization).revokeInvitation(request, observer);
    }

    public void declineInvitation(DeclineInvitationRequest request, String authorization,
            StreamObserver<DeclineInvitationResponse> observer) {
        authenticatedStub(authorization).declineInvitation(request, observer);
    }

    public void resendInvitation(ResendInvitationRequest request, String authorization,
            StreamObserver<CompanyInvitationResponse> observer) {
        authenticatedStub(authorization).resendInvitation(request, observer);
    }

    public void updateMemberRole(UpdateMemberRoleRequest request, String authorization,
            StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).updateMemberRole(request, observer);
    }

    public void suspendMember(MemberActionRequest request, String authorization,
            StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).suspendMember(request, observer);
    }

    public void reactivateMember(MemberActionRequest request, String authorization,
            StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).reactivateMember(request, observer);
    }

    public void removeMember(MemberActionRequest request, String authorization,
            StreamObserver<MembershipResponse> observer) {
        authenticatedStub(authorization).removeMember(request, observer);
    }

    public void transferOwnership(TransferOwnershipRequest request, String authorization,
            StreamObserver<TransferOwnershipResponse> observer) {
        authenticatedStub(authorization).transferOwnership(request, observer);
    }

    /** Concurrencia optimista: tras un deadline, repetirla con la misma versión puede recibir 409. */
    public void updateCompanySettings(UpdateCompanySettingsRequest request, String authorization,
            StreamObserver<CompanySettingsResponse> observer) {
        authenticatedStub(authorization).updateCompanySettings(request, observer);
    }

    public void getMonthClosing(GetMonthClosingRequest request, String authorization,
            StreamObserver<MonthClosingResponse> observer) {
        authenticatedStub(authorization).getMonthClosing(request, observer);
    }

    public void closeMonth(CloseMonthRequest request, String authorization,
            StreamObserver<MonthClosingResponse> observer) {
        authenticatedStub(authorization).closeMonth(request, observer);
    }

    public void reopenMonth(ReopenMonthRequest request, String authorization,
            StreamObserver<MonthClosingResponse> observer) {
        authenticatedStub(authorization).reopenMonth(request, observer);
    }

    public void getTaxFilings(GetTaxFilingsRequest request, String authorization,
            StreamObserver<TaxFilingsResponse> observer) {
        authenticatedStub(authorization).getTaxFilings(request, observer);
    }

    public void markTaxFiling(MarkTaxFilingRequest request, String authorization,
            StreamObserver<TaxFilingsResponse> observer) {
        authenticatedStub(authorization).markTaxFiling(request, observer);
    }

    public void undoTaxFiling(UndoTaxFilingRequest request, String authorization,
            StreamObserver<TaxFilingsResponse> observer) {
        authenticatedStub(authorization).undoTaxFiling(request, observer);
    }

    public void getSubscription(GetSubscriptionRequest request, String authorization,
            StreamObserver<SubscriptionResponse> observer) {
        authenticatedStub(authorization).getSubscription(request, observer);
    }

    public void startSubscriptionCheckout(StartSubscriptionCheckoutRequest request, String authorization,
            StreamObserver<SubscriptionCheckoutResponse> observer) {
        authenticatedStub(authorization).startSubscriptionCheckout(request, observer);
    }

    /** Idempotente por {@code checkout_id}: tras un deadline puede repetirse sin cobrar dos veces. */
    public void confirmSubscriptionCheckout(ConfirmSubscriptionCheckoutRequest request, String authorization,
            StreamObserver<ConfirmSubscriptionCheckoutResponse> observer) {
        authenticatedStub(authorization).confirmSubscriptionCheckout(request, observer);
    }

    public void updateSubscriptionRenewal(UpdateSubscriptionRenewalRequest request, String authorization,
            StreamObserver<SubscriptionResponse> observer) {
        authenticatedStub(authorization).updateSubscriptionRenewal(request, observer);
    }

    /** Cada llamada lleva el deadline, el {@code authorization} del usuario y la correlación del {@code Context}. */
    public void contactSupport(ContactSupportRequest request, String authorization,
            StreamObserver<ContactSupportResponse> observer) {
        authenticatedStub(authorization).contactSupport(request, observer);
    }

    private CompanyServiceGrpc.CompanyServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(CompanyServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static io.grpc.ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
