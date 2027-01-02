package com.sanigest.gateway.controllers.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.contract.billing.v1.PlatformUsageServiceGrpc;
import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.PlatformUsageServiceClient;
import com.sanigest.grpc.company.PlatformServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class PlatformGatewayControllerTest {

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private volatile boolean denied;
    private volatile boolean billingDown;
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Platform().bindService(),
            new Usage().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        var timeout = Duration.ofSeconds(5);
        webClient = WebTestClient.bindToController(new PlatformGatewayController(new PlatformServiceClient(channel,
            timeout),
            new PlatformUsageServiceClient(channel, timeout))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void companiesIncludeTheInvoicesIssuedThisMonth() {
        get("/companies?q= demo &status=TRIAL&plan=PRO&situation=TRIAL_ENDING&page=1&size=5").expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.items[0].name").isEqualTo("Comercial Demo")
            .jsonPath("$.data.items[0].invoices.used").isEqualTo(12)
            .jsonPath("$.data.items[0].invoices.max").isEqualTo(2000)
            .jsonPath("$.data.items[0].lastActivity").isEmpty()
            .jsonPath("$.data.items[1].invoices.used").isEqualTo(0)
            .jsonPath("$.data.totalElements").isEqualTo(2);
        assertEquals(ListPlatformCompaniesRequest.newBuilder().setPage(1).setSize(5).setQuery("demo").setStatus("TRIAL")
            .setPlan("PRO").setSituation("TRIAL_ENDING").build(), received.get(0));
        assertEquals(List.of(2L, 3L), ((CountIssuedInvoicesRequest) received.get(1)).getCompanyIdsList());
    }

    @Test
    void companiesAreStillShownWhenBillingIsDown() {
        billingDown = true;
        get("/companies").expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].invoices.used").isEmpty()
            .jsonPath("$.data.items[0].users.used").isEqualTo(4);
    }

    @Test
    void openingACompanySendsTheReasonInTheBody() {
        open("2", Map.of("reason", " Reclamo de un cobro ")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.company.invoices.used").isEqualTo(12)
            .jsonPath("$.data.email").isEqualTo("contacto@demo.test")
            .jsonPath("$.data.payments[0].declineReason").isEqualTo("Fondos insuficientes");
        assertEquals("Reclamo de un cobro", ((OpenPlatformCompanyRequest) received.get(0)).getReason());
    }

    @Test
    void complimentarySendsTheDecisionAndTheReason() {
        complimentary(Map.of("complimentary", true, "reason", "Empresa propia")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.company.complimentary").isEqualTo(true)
            .jsonPath("$.data.company.invoices.used").isEqualTo(12);
        assertEquals(SetComplimentaryPlanRequest.newBuilder().setCompanyId(2).setComplimentary(true)
            .setReason("Empresa propia").build(), received.get(0));
        received.clear();
        complimentary(Map.of("reason", "Empresa propia")).expectStatus().isBadRequest();
        complimentary(Map.of("complimentary", "true", "reason", "Empresa propia")).expectStatus().isBadRequest();
        complimentary(Map.of("complimentary", true)).expectStatus().isBadRequest();
        webClient.put().uri("/platform/companies/2/complimentary")
            .bodyValue(Map.of("complimentary", true, "reason", "Propia"))
            .exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec complimentary(Object body) {
        return webClient.put().uri("/platform/companies/2/complimentary").header("Authorization", "Bearer t")
            .bodyValue(body)
            .exchange();
    }

    @Test
    void theTrialAndTheSuspensionSendTheDecisionAndTheReason() {
        change("trial", Map.of("endsOn", "2027-01-31", "reason", "Pidió más tiempo")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.company.invoices.used").isEqualTo(12)
            .jsonPath("$.data.company.paid").isEqualTo(false);
        assertEquals(ExtendTrialRequest.newBuilder().setCompanyId(2).setEndsOn("2027-01-31").setReason("Pidió más tiempo")
            .build(), received.get(0));
        received.clear();
        change("suspension", Map.of("suspended", true, "reason", "Uso indebido")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.company.status").isEqualTo("SUSPENDED");
        assertEquals(SetCompanySuspensionRequest.newBuilder().setCompanyId(2).setSuspended(true).setReason("Uso indebido")
            .build(), received.get(0));
        received.clear();
        change("trial", Map.of("reason", "Pidió más tiempo")).expectStatus().isBadRequest();
        change("trial", Map.of("endsOn", 30, "reason", "Pidió más tiempo")).expectStatus().isBadRequest();
        change("suspension", Map.of("suspended", "true", "reason", "Uso indebido")).expectStatus().isBadRequest();
        change("suspension", Map.of("suspended", true)).expectStatus().isBadRequest();
        for (var path : List.of("trial", "suspension")) {
            webClient.put().uri("/platform/companies/2/" + path).bodyValue(Map.of("reason", "Uso indebido")).exchange()
                .expectStatus().isUnauthorized();
        }
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec change(String path, Object body) {
        return webClient.put().uri("/platform/companies/2/" + path).header("Authorization", "Bearer t").bodyValue(body)
            .exchange();
    }

    @Test
    void summaryPaymentsAndAccessesAreMapped() {
        get("/summary").expectStatus().isOk().expectBody()
            .jsonPath("$.data.statuses.TRIAL").isEqualTo(3)
            .jsonPath("$.data.months[0].collected").isEqualTo("1500.00");
        get("/payments?result=DECLINED").expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].companyName").isEqualTo("Comercial Demo")
            .jsonPath("$.data.items[0].payment.approved").isEqualTo(false);
        get("/accesses").expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].actorEmail").isEqualTo("paula@sanigest.test")
            .jsonPath("$.data.items[0].companyId").isEmpty()
            .jsonPath("$.data.items[0].reason").isEmpty();
    }

    @Test
    void aDenialIs403AndNeverAsksBilling() {
        denied = true;
        get("/companies").expectStatus().isForbidden();
        get("/summary").expectStatus().isForbidden();
        assertTrue(received.stream().noneMatch(CountIssuedInvoicesRequest.class::isInstance));
    }

    @Test
    void rejectsBadShapesAndMissingCredentialsWithoutCallingTheServices() {
        open("2", Map.of()).expectStatus().isBadRequest();
        open("x", Map.of("reason", "Soporte")).expectStatus().isBadRequest();
        open("2", Map.of("reason", "Soporte", "actor", "otra persona")).expectStatus().isBadRequest();
        get("/companies?size=101").expectStatus().isBadRequest();
        get("/companies?q=" + "x".repeat(101)).expectStatus().isBadRequest();
        for (var path : List.of("/summary", "/companies", "/payments", "/accesses")) {
            webClient.get().uri("/platform" + path).exchange().expectStatus().isUnauthorized();
        }
        webClient.post().uri("/platform/companies/2/open").bodyValue(Map.of("reason", "Soporte")).exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/platform" + path).header("Authorization", "Bearer t").exchange();
    }

    private WebTestClient.ResponseSpec open(String id, Object body) {
        return webClient.post().uri("/platform/companies/" + id + "/open").header("Authorization", "Bearer t")
            .bodyValue(body)
            .exchange();
    }

    private <T> void reply(Message request, T response, StreamObserver<T> observer) {
        received.add(request);
        if (denied) {
            observer.onError(Status.PERMISSION_DENIED.withDescription("Access denied").asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }

    private final class Platform extends PlatformServiceGrpc.PlatformServiceImplBase {
        private final PlatformCompany demo = PlatformCompany.newBuilder().setCompanyId(2).setName("Comercial Demo")
            .setPlan("PRO").setStatus("TRIAL").setActiveUsers(4).setMaxUsers(15).setMaxInvoices(2000)
            .setCreatedAt(Timestamp.newBuilder().setSeconds(60)).build();
        private final SubscriptionPayment payment = SubscriptionPayment.newBuilder().setPlan("PRO").setAmount("3500.00")
            .setCurrency("DOP").setDeclineReason("Fondos insuficientes").build();

        @Override
        public void getPlatformSummary(GetPlatformSummaryRequest request, StreamObserver<PlatformSummaryResponse> observer) {
            reply(request, PlatformSummaryResponse.newBuilder().setCurrency("DOP")
                .addStatuses(PlatformStatusCount.newBuilder().setStatus("TRIAL").setCompanies(3))
                .addMonths(PlatformMonth.newBuilder().setMonth("2026-12").setCollected("1500.00")).build(), observer);
        }

        @Override
        public void listPlatformCompanies(ListPlatformCompaniesRequest request,
                StreamObserver<ListPlatformCompaniesResponse> observer) {
            reply(request, ListPlatformCompaniesResponse.newBuilder().addCompanies(demo)
                .addCompanies(demo.toBuilder().setCompanyId(3).setName("Otra"))
                .setPage(PageInfo.newBuilder().setTotalElements(2)).build(), observer);
        }

        @Override
        public void openPlatformCompany(OpenPlatformCompanyRequest request,
                StreamObserver<PlatformCompanyDetailResponse> observer) {
            reply(request, PlatformCompanyDetailResponse.newBuilder().setCompany(demo).setEmail("contacto@demo.test")
                .addPayments(payment).build(), observer);
        }

        @Override
        public void extendTrial(ExtendTrialRequest request, StreamObserver<PlatformCompanyDetailResponse> observer) {
            reply(request, PlatformCompanyDetailResponse.newBuilder().setCompany(demo).build(), observer);
        }

        @Override
        public void setCompanySuspension(SetCompanySuspensionRequest request,
                StreamObserver<PlatformCompanyDetailResponse> observer) {
            reply(request, PlatformCompanyDetailResponse.newBuilder().setCompany(demo.toBuilder().setStatus("SUSPENDED")).build(),
                observer);
        }

        @Override
        public void setComplimentaryPlan(SetComplimentaryPlanRequest request,
                StreamObserver<PlatformCompanyDetailResponse> observer) {
            reply(request, PlatformCompanyDetailResponse.newBuilder()
                .setCompany(demo.toBuilder().setComplimentary(request.getComplimentary())).build(), observer);
        }

        @Override
        public void listPlatformPayments(ListPlatformPaymentsRequest request,
                StreamObserver<ListPlatformPaymentsResponse> observer) {
            reply(request, ListPlatformPaymentsResponse.newBuilder().addPayments(PlatformPayment.newBuilder()
                .setCompanyId(2).setCompanyName("Comercial Demo").setPayment(payment)).build(), observer);
        }

        @Override
        public void listPlatformAccesses(ListPlatformAccessesRequest request,
                StreamObserver<ListPlatformAccessesResponse> observer) {
            reply(request, ListPlatformAccessesResponse.newBuilder().addAccesses(PlatformAccess.newBuilder()
                .setActorEmail("paula@sanigest.test").setAction("SUMMARY_VIEWED")).build(), observer);
        }
    }

    private final class Usage extends PlatformUsageServiceGrpc.PlatformUsageServiceImplBase {
        @Override
        public void countIssuedInvoices(CountIssuedInvoicesRequest request,
                StreamObserver<CountIssuedInvoicesResponse> observer) {
            if (billingDown) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            reply(request, CountIssuedInvoicesResponse.newBuilder().putIssued(2, 12).build(), observer);
        }
    }
}
