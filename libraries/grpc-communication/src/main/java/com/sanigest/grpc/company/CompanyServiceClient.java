package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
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

    private CompanyServiceGrpc.CompanyServiceStub authenticatedStub(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return GrpcClient.withTimeout(CompanyServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
    }
}
