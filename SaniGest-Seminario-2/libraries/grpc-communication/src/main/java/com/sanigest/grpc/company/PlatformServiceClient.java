package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.ExtendTrialRequest;
import com.sanigest.contract.company.v1.GetPlatformSummaryRequest;
import com.sanigest.contract.company.v1.ListPlatformAccessesRequest;
import com.sanigest.contract.company.v1.ListPlatformAccessesResponse;
import com.sanigest.contract.company.v1.ListPlatformCompaniesRequest;
import com.sanigest.contract.company.v1.ListPlatformCompaniesResponse;
import com.sanigest.contract.company.v1.ListPlatformPaymentsRequest;
import com.sanigest.contract.company.v1.ListPlatformPaymentsResponse;
import com.sanigest.contract.company.v1.OpenPlatformCompanyRequest;
import com.sanigest.contract.company.v1.PlatformCompanyDetailResponse;
import com.sanigest.contract.company.v1.PlatformServiceGrpc;
import com.sanigest.contract.company.v1.PlatformSummaryResponse;
import com.sanigest.contract.company.v1.SetCompanySuspensionRequest;
import com.sanigest.contract.company.v1.SetComplimentaryPlanRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente del panel de plataforma (company-service). El canal pertenece al llamador; cada llamada lleva el
 * deadline configurado, el header {@code authorization} del usuario y el identificador de correlación. No reintenta.
 */
public class PlatformServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public PlatformServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getPlatformSummary(GetPlatformSummaryRequest request, String authorization,
            StreamObserver<PlatformSummaryResponse> observer) {
        authenticatedStub(authorization).getPlatformSummary(request, observer);
    }

    public void listPlatformCompanies(ListPlatformCompaniesRequest request, String authorization,
            StreamObserver<ListPlatformCompaniesResponse> observer) {
        authenticatedStub(authorization).listPlatformCompanies(request, observer);
    }

    public void openPlatformCompany(OpenPlatformCompanyRequest request, String authorization,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        authenticatedStub(authorization).openPlatformCompany(request, observer);
    }

    public void setComplimentaryPlan(SetComplimentaryPlanRequest request, String authorization,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        authenticatedStub(authorization).setComplimentaryPlan(request, observer);
    }

    public void extendTrial(ExtendTrialRequest request, String authorization,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        authenticatedStub(authorization).extendTrial(request, observer);
    }

    public void setCompanySuspension(SetCompanySuspensionRequest request, String authorization,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        authenticatedStub(authorization).setCompanySuspension(request, observer);
    }

    public void listPlatformPayments(ListPlatformPaymentsRequest request, String authorization,
            StreamObserver<ListPlatformPaymentsResponse> observer) {
        authenticatedStub(authorization).listPlatformPayments(request, observer);
    }

    public void listPlatformAccesses(ListPlatformAccessesRequest request, String authorization,
            StreamObserver<ListPlatformAccessesResponse> observer) {
        authenticatedStub(authorization).listPlatformAccesses(request, observer);
    }

    private PlatformServiceGrpc.PlatformServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(PlatformServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
