package com.sanigest.gateway.controllers.subscription;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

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

class SubscriptionGatewayControllerTest {

    private static final String CHECKOUT = "16e6b328-d953-4ebc-a277-c301a0ac182d";
    private static final String BASE = "/companies/10/subscription";

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new SubscriptionGatewayController(
            new CompanyServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void returnsTheSubscriptionWithMoneyAsTextAndNoCard() {
        webClient.get().uri(BASE).header("Authorization", "Bearer t").exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.status").isEqualTo("TRIAL")
            .jsonPath("$.data.periodEnd").isEqualTo("1970-01-01T00:01:00Z")
            .jsonPath("$.data.card").isEmpty()
            .jsonPath("$.data.activeUsers").isEqualTo(2)
            .jsonPath("$.data.upgradePrice").isEqualTo("1000.00")
            .jsonPath("$.data.suspensionReason").isEmpty()
            .jsonPath("$.data.plans[0].price").isEqualTo("1500.00");
    }

    @Test
    void startsAndConfirmsACheckout() {
        post("/checkouts", Map.of("plan", "PRO")).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.checkoutId").isEqualTo(CHECKOUT).jsonPath("$.data.provider").isEqualTo("SIMULATED");
        post("/checkouts/" + CHECKOUT + "/confirm", Map.of("result", "DECLINED")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.approved").isEqualTo(false)
            .jsonPath("$.data.declineReason").isEqualTo("Fondos insuficientes");
        assertEquals("PRO", ((StartSubscriptionCheckoutRequest) received.get(0)).getPlan());
        assertEquals("DECLINED", ((ConfirmSubscriptionCheckoutRequest) received.get(1)).getPaymentResult());
    }

    @Test
    void sendsAMessageToSaniGest() {
        post("/support", Map.of("message", "Necesito\nayuda")).expectStatus().isAccepted();
        assertEquals("Necesito\nayuda", ((ContactSupportRequest) received.get(0)).getMessage());
        received.clear();
        post("/support", Map.of()).expectStatus().isBadRequest();
        post("/support", Map.of("message", "Necesito ayuda", "email", "otro@example.com")).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void mapsAServiceConflictTo409() {
        webClient.put().uri(BASE + "/renewal").header("Authorization", "Bearer t")
            .bodyValue(Map.of("autoRenew", true, "plan", "PRO")).exchange().expectStatus().isEqualTo(409);
    }

    @Test
    void rejectsCardDataBadShapesAndMissingCredentialsWithoutCallingTheService() {
        post("/checkouts", Map.of("plan", "PRO", "cardNumber", "4242424242424242")).expectStatus().isBadRequest();
        post("/checkouts/no-uuid/confirm", Map.of("result", "APPROVED")).expectStatus().isBadRequest();
        webClient.put().uri(BASE + "/renewal").header("Authorization", "Bearer t")
            .bodyValue(Map.of("autoRenew", "true", "plan", "PRO")).exchange().expectStatus().isBadRequest();
        webClient.get().uri("/companies/x/subscription").header("Authorization", "Bearer t").exchange()
            .expectStatus().isBadRequest();
        webClient.get().uri(BASE).exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec post(String path, Object body) {
        return webClient.post().uri(BASE + path).header("Authorization", "Bearer t").bodyValue(body).exchange();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {
        private final SubscriptionResponse subscription = SubscriptionResponse.newBuilder().setCompanyId(10)
            .setPlan("PRO").setNextPlan("PRO").setStatus("TRIAL").setCurrency("DOP")
            .setActiveUsers(2).setUpgradePrice("1000.00")
            .setPeriodEnd(Timestamp.newBuilder().setSeconds(60))
            .addPlans(SubscriptionPlanInfo.newBuilder().setCode("BASIC").setPrice("1500.00")).build();

        @Override
        public void getSubscription(GetSubscriptionRequest request, StreamObserver<SubscriptionResponse> observer) {
            reply(request, subscription, observer);
        }

        @Override
        public void startSubscriptionCheckout(StartSubscriptionCheckoutRequest request,
                StreamObserver<SubscriptionCheckoutResponse> observer) {
            reply(request, SubscriptionCheckoutResponse.newBuilder().setCheckoutId(CHECKOUT).setPlan("PRO")
                .setAmount("3500.00").setCurrency("DOP").setProvider("SIMULATED").build(), observer);
        }

        @Override
        public void confirmSubscriptionCheckout(ConfirmSubscriptionCheckoutRequest request,
                StreamObserver<ConfirmSubscriptionCheckoutResponse> observer) {
            reply(request, ConfirmSubscriptionCheckoutResponse.newBuilder().setDeclineReason("Fondos insuficientes")
                .setSubscription(subscription).build(), observer);
        }

        @Override
        public void updateSubscriptionRenewal(UpdateSubscriptionRenewalRequest request,
                StreamObserver<SubscriptionResponse> observer) {
            observer.onError(Status.ALREADY_EXISTS.withDescription("La suscripción no está activa").asRuntimeException());
        }

        @Override
        public void contactSupport(ContactSupportRequest request, StreamObserver<ContactSupportResponse> observer) {
            reply(request, ContactSupportResponse.getDefaultInstance(), observer);
        }

        private <T> void reply(Message request, T response, StreamObserver<T> observer) {
            received.add(request);
            observer.onNext(response);
            observer.onCompleted();
        }
    }
}
