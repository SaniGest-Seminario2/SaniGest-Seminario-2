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

class TaxFilingGatewayControllerTest {

    private static final String BASE = "/companies/10/tax-filings";

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new TaxFilingGatewayController(
            new CompanyServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void returnsTheFilingsAndTheHistoryOfTheMonth() {
        webClient.get().uri(BASE + "?month=2026-11").header("Authorization", "Bearer t").exchange().expectStatus()
            .isOk().expectBody()
            .jsonPath("$.data.month").isEqualTo("2026-11")
            .jsonPath("$.data.filings[0].form").isEqualTo("606")
            .jsonPath("$.data.filings[0].filedOn").isEqualTo("2026-12-10")
            .jsonPath("$.data.filings[0].actorName").isEqualTo("Ana Pérez")
            .jsonPath("$.data.events[0].action").isEqualTo("UNDONE")
            .jsonPath("$.data.events[0].filedOn").isEmpty()
            .jsonPath("$.data.events[1].action").isEqualTo("FILED")
            .jsonPath("$.data.events[1].occurredAt").isEqualTo("1970-01-01T00:01:00Z");
        assertEquals("2026-11", ((GetTaxFilingsRequest) received.getFirst()).getMonth());
    }

    @Test
    void marksAndUndoes() {
        post("/mark", Map.of("month", "2026-11", "form", "606", "filedOn", "2026-12-10")).expectStatus().isOk();
        assertEquals(MarkTaxFilingRequest.newBuilder().setCompanyId(10).setMonth("2026-11").setForm("606")
            .setFiledOn("2026-12-10").build(), received.get(0));
        // Repeating it clashes with the current status.
        post("/undo", Map.of("month", "2026-11", "form", "606")).expectStatus().isEqualTo(409);
        assertEquals("606", ((UndoTaxFilingRequest) received.get(1)).getForm());
    }

    @Test
    void rejectsBadShapesAndMissingCredentialsWithoutCallingTheService() {
        post("/mark", Map.of("month", "2026-11", "form", "606")).expectStatus().isBadRequest();
        post("/undo", Map.of("month", "2026-11", "form", "606", "filedOn", "2026-12-10")).expectStatus().isBadRequest();
        webClient.get().uri(BASE).header("Authorization", "Bearer t").exchange().expectStatus().isBadRequest();
        webClient.get().uri(BASE + "?month=2026-11").exchange().expectStatus().isUnauthorized();
        webClient.post().uri(BASE + "/undo").bodyValue(Map.of("month", "2026-11", "form", "606")).exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec post(String path, Object body) {
        return webClient.post().uri(BASE + path).header("Authorization", "Bearer t").bodyValue(body).exchange();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {
        private final TaxFilingEvent filed = TaxFilingEvent.newBuilder().setForm("606").setFiled(true).setFiledOn("2026-12-10")
            .setActorName("Ana Pérez").setOccurredAt(Timestamp.newBuilder().setSeconds(60)).build();
        private final TaxFilingsResponse state = TaxFilingsResponse.newBuilder().setCompanyId(10).setMonth("2026-11")
            .addFilings(filed).addEvents(TaxFilingEvent.newBuilder().setForm("607")).addEvents(filed).build();

        @Override
        public void getTaxFilings(GetTaxFilingsRequest request, StreamObserver<TaxFilingsResponse> observer) {
            received.add(request);
            observer.onNext(state);
            observer.onCompleted();
        }

        @Override
        public void markTaxFiling(MarkTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
            received.add(request);
            observer.onNext(state);
            observer.onCompleted();
        }

        @Override
        public void undoTaxFiling(UndoTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
            received.add(request);
            observer.onError(Status.ALREADY_EXISTS.asRuntimeException());
        }
    }
}
