package com.sanigest.gateway.controllers.company;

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

class MonthClosingGatewayControllerTest {

    private static final String BASE = "/companies/10/month-closing";

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new MonthClosingGatewayController(
            new CompanyServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void returnsTheStateWithNullsInsteadOfBlanks() {
        webClient.get().uri(BASE).header("Authorization", "Bearer t").exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.closedThrough").isEmpty()
            .jsonPath("$.data.lastClosableMonth").isEqualTo("2026-11")
            .jsonPath("$.data.events[0].action").isEqualTo("REOPENED")
            .jsonPath("$.data.events[0].reason").isEqualTo("Faltó una compra")
            .jsonPath("$.data.events[0].actorName").isEmpty()
            .jsonPath("$.data.events[1].action").isEqualTo("CLOSED")
            .jsonPath("$.data.events[1].reason").isEmpty()
            .jsonPath("$.data.events[1].occurredAt").isEqualTo("1970-01-01T00:01:00Z");
    }

    @Test
    void closesAndReopens() {
        post("/close", Map.of("month", "2026-11")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.closedThrough").isEqualTo("2026-11-30");
        assertEquals(CloseMonthRequest.newBuilder().setCompanyId(10).setMonth("2026-11").build(), received.get(0));
        // Repeating it clashes with the current status.
        post("/reopen", Map.of("month", "2026-11", "reason", "Faltó una compra")).expectStatus().isEqualTo(409);
        assertEquals("Faltó una compra", ((ReopenMonthRequest) received.get(1)).getReason());
    }

    @Test
    void rejectsBadShapesAndMissingCredentialsWithoutCallingTheService() {
        post("/close", Map.of()).expectStatus().isBadRequest();
        post("/close", Map.of("month", "2026-11", "reason", "x")).expectStatus().isBadRequest();
        post("/reopen", Map.of("month", "2026-11")).expectStatus().isBadRequest();
        webClient.get().uri("/companies/x/month-closing").header("Authorization", "Bearer t").exchange()
            .expectStatus().isBadRequest();
        webClient.get().uri(BASE).exchange().expectStatus().isUnauthorized();
        webClient.post().uri(BASE + "/close").bodyValue(Map.of("month", "2026-11")).exchange().expectStatus()
            .isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec post(String path, Object body) {
        return webClient.post().uri(BASE + path).header("Authorization", "Bearer t").bodyValue(body).exchange();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {
        private final MonthClosingResponse state = MonthClosingResponse.newBuilder().setCompanyId(10)
            .setLastClosableMonth("2026-11")
            .addEvents(MonthClosingEvent.newBuilder().setMonth("2026-11").setReason("Faltó una compra"))
            .addEvents(MonthClosingEvent.newBuilder().setClosed(true).setMonth("2026-11").setActorName("Ana Pérez")
                .setOccurredAt(Timestamp.newBuilder().setSeconds(60))).build();

        @Override
        public void getMonthClosing(GetMonthClosingRequest request, StreamObserver<MonthClosingResponse> observer) {
            observer.onNext(state);
            observer.onCompleted();
        }

        @Override
        public void closeMonth(CloseMonthRequest request, StreamObserver<MonthClosingResponse> observer) {
            received.add(request);
            observer.onNext(state.toBuilder().setClosedThrough("2026-11-30").build());
            observer.onCompleted();
        }

        @Override
        public void reopenMonth(ReopenMonthRequest request, StreamObserver<MonthClosingResponse> observer) {
            received.add(request);
            observer.onError(Status.ALREADY_EXISTS.asRuntimeException());
        }
    }
}
