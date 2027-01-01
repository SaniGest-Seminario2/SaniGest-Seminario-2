package com.sanigest.gateway.controllers.movement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.ReconciliationServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Bank reconciliation against a simulated gRPC Billing Service: form of the requests, responses and errors. */
class ReconciliationGatewayControllerTest {

    private static final String ACCOUNT = "00000000-0000-4000-b000-000000000001";
    private static final String LINE = "00000000-0000-4000-c000-000000000001";
    private static final String BASE = "/companies/10/money-accounts/" + ACCOUNT + "/reconciliation";
    private static final String PERIOD = "?from=2026-12-01&to=2026-12-31";

    private final List<Object> received = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new ReconciliationGatewayController(
            new ReconciliationServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Object body) {
        var spec = webClient.method(method).uri(BASE + path).header("Authorization", "Bearer t");
        return body == null ? spec.exchange() : spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        for (String path : List.of("", "/movements")) webClient.get().uri(BASE + path).exchange().expectStatus()
            .isUnauthorized();
        for (String path : List.of("/statement-lines", "/statement-lines/" + LINE + "/movements")) {
            webClient.delete().uri(BASE + path).exchange().expectStatus().isUnauthorized();
        }
        for (String path : List.of("/statement-lines/import", "/suggestions")) {
            webClient.post().uri(BASE + path).bodyValue(Map.of()).exchange().expectStatus().isUnauthorized();
        }
        webClient.put().uri(BASE + "/statement-lines/" + LINE + "/movements").bodyValue(Map.of()).exchange()
            .expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void readsThePeriodWithItsSummary() {
        send(HttpMethod.GET, PERIOD + "&status=PENDING&page=1&size=5", null).expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].amount").isEqualTo("-25.00")
            .jsonPath("$.data.items[0].reference").isEmpty()
            .jsonPath("$.data.items[0].movements").isEmpty()
            .jsonPath("$.data.items[0].reconciledAt").isEmpty()
            .jsonPath("$.data.items[0].suggestion.number").isEqualTo("MOV-000001")
            .jsonPath("$.data.items[0].suggestion.origin").isEqualTo("MANUAL")
            .jsonPath("$.data.items[0].suggestion.party").isEmpty()
            .jsonPath("$.data.summary.pendingLines").isEqualTo(3)
            .jsonPath("$.data.summary.difference").isEqualTo("-5.00")
            .jsonPath("$.data.included").isEqualTo(true);
        var request = (GetReconciliationRequest) received.getFirst();
        assertEquals(GetReconciliationRequest.newBuilder().setCompanyId(10).setAccountId(ACCOUNT).setFrom("2026-12-01")
            .setTo("2026-12-31").setStatus(StatementLineStatus.STATEMENT_LINE_STATUS_PENDING).setPage(1).setSize(5).build(), request);
        send(HttpMethod.GET, PERIOD + "&status=OTHER", null).expectStatus().isBadRequest();

        send(HttpMethod.GET, "/movements" + PERIOD + "&search= MOV ", null).expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].number").isEqualTo("MOV-000001");
        assertEquals("MOV", ((ListUnreconciledMovementsRequest) received.getLast()).getQuery());
    }

    @Test
    void importsRows() {
        var row = Map.of("date", "2026-12-10", "description", "Comisión", "amount", "-25.00", "occurrence", 2);
        send(HttpMethod.POST, "/statement-lines/import", Map.of("rows", List.of(row), "validateOnly", true)).expectStatus().isOk()
            .expectBody().jsonPath("$.data.newCount").isEqualTo(1).jsonPath("$.data.existingRows[0]").isEqualTo(4);
        var request = (ImportStatementRequest) received.getFirst();
        assertTrue(request.getValidateOnly());
        assertEquals(StatementRow.newBuilder().setDate("2026-12-10").setDescription("Comisión").setAmount("-25.00")
            .setOccurrence(2).build(), request.getRows(0));
        send(HttpMethod.POST, "/statement-lines/import", Map.of("rows", List.of(Map.of("amount", 25, "x", "y"))))
            .expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("rows[0].amount: Must be text; rows[0].x: Field not allowed");
        assertEquals(1, received.size());
    }

    @Test
    void reconcilesUndoesAndDeletes() {
        String movements = "/statement-lines/" + LINE + "/movements";
        send(HttpMethod.PUT, movements, Map.of("movementIds", List.of("m-1"))).expectStatus().isOk().expectBody()
            .jsonPath("$.data.reconciledBy").isEqualTo("Ana")
            .jsonPath("$.data.reconciledAt").isEqualTo("2027-01-15T08:00:00Z")
            .jsonPath("$.data.movements[0].number").isEqualTo("MOV-000001");
        assertEquals(LINE, ((ReconcileLineRequest) received.getLast()).getLineId());
        send(HttpMethod.PUT, movements, Map.of("movementIds", List.of())).expectStatus().isBadRequest();
        send(HttpMethod.DELETE, movements, null).expectStatus().isOk().expectBody().jsonPath("$.data.reconciledBy").isEmpty();
        send(HttpMethod.POST, "/suggestions", Map.of("from", "2026-12-01", "to", "2026-12-31")).expectStatus().isOk()
            .expectBody().jsonPath("$.data.count").isEqualTo(2);
        send(HttpMethod.DELETE, "/statement-lines" + PERIOD, null).expectStatus().isOk().expectBody().jsonPath("$.data.count").isEqualTo(2);
        assertEquals("2026-12-31", ((ReconciliationPeriodRequest) received.getLast()).getTo());

        failWith.set(Status.ALREADY_EXISTS.withDescription("x"));
        send(HttpMethod.PUT, movements, Map.of("movementIds", List.of("m-1"))).expectStatus().isEqualTo(409);
        failWith.set(Status.INVALID_ARGUMENT.withDescription("plan: reconciliationNotInPlan"));
        send(HttpMethod.POST, "/suggestions", Map.of()).expectStatus().isBadRequest();
    }

    private final class Backend extends ReconciliationServiceGrpc.ReconciliationServiceImplBase {

        private static final AccountMovement MOVEMENT = AccountMovement.newBuilder().setId("m-1").setNumber("MOV-000001")
            .setDate("2026-12-10").setConcept("Comisión").setAmount("-25.00").setOrigin(MovementOrigin.MOVEMENT_ORIGIN_MANUAL).build();

        private static StatementLine.Builder line() {
            return StatementLine.newBuilder().setId(LINE).setDate("2026-12-10").setDescription("Cargo").setAmount("-25.00");
        }

        private <T> void reply(Object request, StreamObserver<T> observer, T response) {
            received.add(request);
            if (failWith.get() != null) {
                observer.onError(failWith.get().asRuntimeException());
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void importStatement(ImportStatementRequest request, StreamObserver<ImportStatementResponse> observer) {
            reply(request, observer, ImportStatementResponse.newBuilder().setNewCount(1).addExistingRows(4).build());
        }

        @Override
        public void getReconciliation(GetReconciliationRequest request, StreamObserver<ReconciliationResponse> observer) {
            reply(request, observer, ReconciliationResponse.newBuilder().addLines(line().setSuggestion(MOVEMENT))
                .setSummary(ReconciliationSummary.newBuilder().setPendingLines(3).setStatementNet("0.00").setMovementsNet("5.00")
                    .setDifference("-5.00")).setIncluded(true).build());
        }

        @Override
        public void listUnreconciledMovements(ListUnreconciledMovementsRequest request,
                StreamObserver<ListUnreconciledMovementsResponse> observer) {
            reply(request, observer, ListUnreconciledMovementsResponse.newBuilder().addMovements(MOVEMENT).build());
        }

        @Override
        public void reconcileLine(ReconcileLineRequest request, StreamObserver<StatementLine> observer) {
            reply(request, observer, line().addMovements(MOVEMENT).setReconciledBy("Ana")
                .setReconciledAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000)).build());
        }

        @Override
        public void reconcileSuggested(ReconciliationPeriodRequest request, StreamObserver<ReconciliationCount> observer) {
            reply(request, observer, ReconciliationCount.newBuilder().setCount(2).build());
        }

        @Override
        public void undoReconciliation(UndoReconciliationRequest request, StreamObserver<StatementLine> observer) {
            reply(request, observer, line().build());
        }

        @Override
        public void deleteStatementLines(ReconciliationPeriodRequest request, StreamObserver<ReconciliationCount> observer) {
            reply(request, observer, ReconciliationCount.newBuilder().setCount(2).build());
        }
    }
}
