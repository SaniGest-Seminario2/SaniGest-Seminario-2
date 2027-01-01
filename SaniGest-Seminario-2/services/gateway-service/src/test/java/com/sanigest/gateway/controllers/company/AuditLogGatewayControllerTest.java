package com.sanigest.gateway.controllers.company;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

import com.google.protobuf.Timestamp;

class AuditLogGatewayControllerTest {

    private static final String BASE = "/companies/10/audit";

    private final List<ListAuditLogRequest> received = new CopyOnWriteArrayList<>();
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new AuditLogGatewayController(
            new CompanyServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void forwardsTheFiltersAndTellsWhatChanged() {
        get(BASE + "?from=2027-01-01&to=2027-01-31&actorUserId=u&documentType=SALES_INVOICE&documentId=7&action=UPDATED&page=2&size=20")
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.totalElements").isEqualTo(41)
            .jsonPath("$.data.items[0].actorName").isEqualTo("Ana Pérez")
            .jsonPath("$.data.items[0].occurredAt").isEqualTo("2027-01-02T10:00:00Z")
            .jsonPath("$.data.items[0].documentNumber").isEqualTo("FAC-1")
            .jsonPath("$.data.items[0].targetName").isEmpty()
            .jsonPath("$.data.items[0].changes[0].before").isEqualTo("50000.00")
            .jsonPath("$.data.items[0].changes[0].after").isEqualTo("45000.00")
            .jsonPath("$.data.items[0].changes[1].before").isEmpty()
            .jsonPath("$.data.items[0].omittedChanges").isEqualTo(3)
            // The system.
            .jsonPath("$.data.items[1].actorUserId").isEmpty();
        assertEquals(ListAuditLogRequest.newBuilder().setCompanyId(10).setFrom("2027-01-01").setTo("2027-01-31")
            .setActorUserId("u").setDocumentType("SALES_INVOICE").setDocumentId("7").setAction("UPDATED").setPage(2).setSize(20)
            .build(), received.getFirst());
    }

    @Test
    void rejectsBadPagesAndMissingCredentialsWithoutCallingTheService() {
        get(BASE + "?size=101").expectStatus().isBadRequest();
        get(BASE + "?page=-1").expectStatus().isBadRequest();
        get("/companies/0/audit").expectStatus().isBadRequest();
        webClient.get().uri(BASE).exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec get(String uri) {
        return webClient.get().uri(uri).header("Authorization", "Bearer t").exchange();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {
        @Override
        public void listAuditLog(ListAuditLogRequest request, StreamObserver<ListAuditLogResponse> observer) {
            received.add(request);
            var at = Timestamp.newBuilder().setSeconds(1_798_884_000L);
            observer.onNext(ListAuditLogResponse.newBuilder().setCompanyId(10)
                .addEntries(AuditLogEntry.newBuilder().setId("1").setOccurredAt(at).setActorUserId("u").setActorName("Ana Pérez")
                    .setAction("UPDATED").setDocumentType("SALES_INVOICE").setDocumentId("7").setDocumentNumber("FAC-1")
                    .addChanges(AuditLogChange.newBuilder().setField("total").setBefore("50000.00").setAfter("45000.00"))
                    .addChanges(AuditLogChange.newBuilder().setField("email")).setOmittedChanges(3))
                .addEntries(AuditLogEntry.newBuilder().setId("2").setOccurredAt(at).setAction("ISSUED")
                    .setDocumentType("SALES_INVOICE").setDocumentId("8"))
                .setPage(PageInfo.newBuilder().setPage(2).setSize(20).setTotalElements(41).setTotalPages(3)).build());
            observer.onCompleted();
        }
    }
}
