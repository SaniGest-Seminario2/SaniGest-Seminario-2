package com.sanigest.gateway.controllers.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.catalog.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.catalog.InventoryServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient;

/** {@code /companies/{companyId}/inventory/transfers} against a simulated gRPC Catalog Service. */
class StockTransferGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String KEY = "7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10";
    private static final String FROM = "0b7f3a52-8c1d-4c55-9e0a-7d5f1c2b3a49";
    private static final String TO = "2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";
    private static final String PRODUCT = "5e2d7c10-1f3b-4a6c-8d9e-0a1b2c3d4e5f";
    private static final String TRANSFERS = "/companies/10/inventory/transfers";
    private static final StockTransferActionRequest ACTION = StockTransferActionRequest.newBuilder().setCompanyId(10)
        .setTransferId("t1").setIdempotencyKey(KEY).setVersion(3).build();
    private static final StockTransferQuantity LINE = StockTransferQuantity.newBuilder().setProductId(PRODUCT).setQuantity("2.5").build();

    private final List<Object> received = Collections.synchronizedList(new ArrayList<>());
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new StockTransferGatewayController(new InventoryServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void readsThem() {
        send("GET", "?status=IN_TRANSIT&page=1&size=5", null).expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].number").isEqualTo("TRA-000001").jsonPath("$.data.items[0].lineCount").isEqualTo(1)
            .jsonPath("$.data.items[0].receivedAt").isEqualTo(null).jsonPath("$.data.items[0].notes").isEqualTo(null);
        assertEquals(ListStockTransfersRequest.newBuilder().setCompanyId(10).setPage(1).setSize(5)
            .setStatus(StockTransferStatus.STOCK_TRANSFER_STATUS_IN_TRANSIT).build(), received.getLast());
        send("GET", "/t1", null).expectStatus().isOk().expectBody().jsonPath("$.data.status").isEqualTo("IN_TRANSIT")
            .jsonPath("$.data.sentAt").isEqualTo("2026-12-19T14:00:00Z").jsonPath("$.data.lines[0].received").isEqualTo("1")
            .jsonPath("$.data.lines[0].lot").isEqualTo("MAY").jsonPath("$.data.lines[0].serials[1]").isEqualTo("S2")
            .jsonPath("$.data.lines[0].receivedSerials[0]").isEqualTo("S1");
        received.clear();
        send("GET", "?status=LOST", null).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void savesADraft() {
        var draft = StockTransferDraft.newBuilder().setFromWarehouseId(FROM).setToWarehouseId(TO).setNotes("N")
            .addLines(LINE.toBuilder().setLot("MAY").addSerials("S1")).build();
        var chosen = List.of(Map.of("productId", PRODUCT, "quantity", "2.5", "lot", "MAY", "serials", List.of("S1")));
        var body = Map.of("fromWarehouseId", FROM, "toWarehouseId", TO, "notes", "N", "lines", chosen);
        send("POST", "", body).expectStatus().isCreated();
        assertEquals(CreateStockTransferRequest.newBuilder().setCompanyId(10).setIdempotencyKey(KEY).setDraft(draft).build(), received.getLast());

        var change = new java.util.HashMap<String, Object>(body);
        change.put("version", 3);
        send("PUT", "/t1", change).expectStatus().isOk();
        assertEquals(UpdateStockTransferRequest.newBuilder().setCompanyId(10).setTransferId("t1").setVersion(3).setDraft(draft).build(),
            received.getLast());
    }

    @Test
    void everyActionCarriesItsKeyAndTheVersion() {
        send("POST", "/t1/send", Map.of("version", 3)).expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Transfer sent");
        assertEquals(ACTION, received.getLast());
        send("POST", "/t1/cancel", Map.of("version", 3)).expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Transfer cancelled");
        assertEquals(ACTION, received.getLast());
        send("POST", "/t1/receive", Map.of("version", 3, "lines", lines())).expectStatus().isOk();
        assertEquals(ReceiveStockTransferRequest.newBuilder().setAction(ACTION).addLines(LINE).build(), received.getLast());
        send("POST", "/t1/close", Map.of("version", 3, "reason", "Robo")).expectStatus().isOk();
        assertEquals(CloseStockTransferRequest.newBuilder().setAction(ACTION).setReason("Robo").build(), received.getLast());
    }

    @Test
    void doesNotCallTheServiceIfSomethingIsMissing() {
        for (String action : List.of("send", "receive", "close", "cancel")) {
            webClient.post().uri(TRANSFERS + "/t1/" + action).bodyValue(Map.of("version", 3)).exchange().expectStatus()
                .isUnauthorized();
            send("POST", "/t1/" + action, Map.of()).expectStatus().isBadRequest();
            webClient.post().uri(TRANSFERS + "/t1/" + action).header("Authorization", TOKEN)
                .bodyValue(Map.of("version", 3, "reason", "x", "lines", lines())).exchange().expectStatus().isBadRequest();
        }
        send("POST", "/t1/close", Map.of("version", 3)).expectStatus().isBadRequest();
        send("POST", "", Map.of("fromWarehouseId", FROM, "toWarehouseId", "x", "lines", lines())).expectStatus().isBadRequest();
        send("POST", "/t1/receive", Map.of("version", 3, "lines", List.of(Map.of("productId", PRODUCT, "quantity", "1", "lot", "MAY"))))
            .expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("lines[0].lot: Field not allowed");
        send("POST", "/t1/receive", Map.of("version", 3, "lines", List.of(Map.of("productId", PRODUCT)))).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("lines[0].quantity: Required");
        assertTrue(received.isEmpty());
    }

    private static List<Map<String, Object>> lines() {
        return List.of(Map.of("productId", PRODUCT, "quantity", "2.5"));
    }

    private WebTestClient.ResponseSpec send(String method, String path, Object body) {
        var request = webClient.method(HttpMethod.valueOf(method)).uri(TRANSFERS + path).header("Authorization", TOKEN)
            .header("Idempotency-Key", KEY);
        return body == null ? request.exchange() : request.bodyValue(body).exchange();
    }

    private final class Backend extends InventoryServiceGrpc.InventoryServiceImplBase {

        private static final StockTransfer TRANSFER = StockTransfer.newBuilder().setId("t1").setNumber("TRA-000001")
            .setFromWarehouseId(FROM).setToWarehouseId(TO).setStatus(StockTransferStatus.STOCK_TRANSFER_STATUS_IN_TRANSIT)
            .setCreatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L)).setSentAt(Timestamp.newBuilder().setSeconds(1_797_688_800L))
            .setVersion(4).setLineCount(1)
            .addLines(StockTransferLine.newBuilder().setProductId(PRODUCT).setProductName("Tinta").setSku("TIN-1")
                .setUnit(ProductUnit.PRODUCT_UNIT_BOX).setQuantity("2.5").setReceived("1").setLot("MAY")
                .addSerials("S1").addSerials("S2").addReceivedSerials("S1"))
            .build();

        @Override
        public void listStockTransfers(ListStockTransfersRequest request, StreamObserver<ListStockTransfersResponse> observer) {
            respond(request, ListStockTransfersResponse.newBuilder().addTransfers(TRANSFER.toBuilder().clearLines())
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(6).setTotalPages(2)).build(), observer);
        }

        @Override
        public void getStockTransfer(GetStockTransferRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void createStockTransfer(CreateStockTransferRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void updateStockTransfer(UpdateStockTransferRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void sendStockTransfer(StockTransferActionRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void receiveStockTransfer(ReceiveStockTransferRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void closeStockTransfer(CloseStockTransferRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        @Override
        public void cancelStockTransfer(StockTransferActionRequest request, StreamObserver<StockTransfer> observer) {
            respond(request, TRANSFER, observer);
        }

        private <T> void respond(Object request, T response, StreamObserver<T> observer) {
            received.add(request);
            observer.onNext(response);
            observer.onCompleted();
        }
    }
}
