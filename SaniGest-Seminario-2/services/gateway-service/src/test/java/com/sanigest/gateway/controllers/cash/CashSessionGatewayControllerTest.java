package com.sanigest.gateway.controllers.cash;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.CashSessionServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Cash register against a simulated gRPC Billing Service: form of the requests, responses and errors. */
class CashSessionGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String SESSION = "00000000-0000-4000-a000-000000000001";
    private static final String INVOICE = "00000000-0000-4000-c000-000100000011";
    private static final String ACCOUNT = "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final List<ListSessionsRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<CloseSessionRequest> closed = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterCollectionRequest> collected = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new CashSessionGatewayController(new CashSessionServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec post(String path, Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/cash-sessions" + path).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    private static Map<String, Object> collectionBody() {
        var body = new HashMap<String, Object>();
        body.put("invoiceId", INVOICE);
        body.put("invoiceVersion", 3);
        body.put("sessionVersion", 2);
        body.put("tenders", List.of(Map.of("method", "CASH", "account", ACCOUNT, "amount", "3000.00"),
            Map.of("method", "TRANSFER", "account", ACCOUNT, "amount", "100.00", "reference", "TRX-1")));
        return body;
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/cash-sessions/current").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/companies/10/cash-sessions").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void readsTheCurrentSession() {
        webClient.get().uri("/companies/10/cash-sessions/current").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.number").isEqualTo("CAJ-000001")
            .jsonPath("$.data.status").isEqualTo("OPEN")
            .jsonPath("$.data.totals.expectedCash").isEqualTo("2624.00")
            .jsonPath("$.data.version").isEqualTo(2);
    }

    @Test
    void readsTheCashSalesAndRefundsOfASession() {
        webClient.get().uri("/companies/10/cash-sessions/" + SESSION).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.totals.cashSales").isEqualTo("118.00")
            .jsonPath("$.data.totals.cashRefunds").isEqualTo("18.00")
            .jsonPath("$.data.collections.length()").isEqualTo(0)
            .jsonPath("$.data.sales[0].number").isEqualTo("FAC-000002")
            .jsonPath("$.data.sales[0].amount").isEqualTo("118.00")
            .jsonPath("$.data.refunds[0].invoiceId").isEqualTo(INVOICE)
            .jsonPath("$.data.refunds[0].number").isEqualTo("NC-000001");
    }

    @Test
    void listsTranslatingFilters() {
        webClient.get().uri("/companies/10/cash-sessions?status=CLOSED&from=2027-01-01&to=2027-01-31&page=1&size=5")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("$.data.totalElements").isEqualTo(1);

        var request = listed.getFirst();
        assertEquals(CashSessionStatus.CASH_SESSION_STATUS_CLOSED, request.getStatus());
        assertEquals("2027-01-01", request.getFrom());
        assertEquals(1, request.getPage());

        webClient.get().uri("/companies/10/cash-sessions?status=closed").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertEquals(1, listed.size());
    }

    @Test
    void writesNeedAnIdempotencyKey() {
        post("", Map.of("openingFloat", "500.00", "durationHours", 8), null).expectStatus().isBadRequest();
        post("", Map.of("openingFloat", "500.00"), KEY).expectStatus().isBadRequest();
        post("", Map.of("openingFloat", "500.00", "durationHours", "8"), KEY).expectStatus().isBadRequest();
        post("", Map.of("openingFloat", "500.00", "durationHours", 8), KEY).expectStatus().isCreated()
            .expectBody().jsonPath("$.message").isEqualTo("Cash shift opened")
            .jsonPath("$.data.expiresAt").isEqualTo("2027-01-15T16:00:00Z")
            .jsonPath("$.data.expired").isEqualTo(false);
    }

    @Test
    void extendsForwardingHoursAndVersion() {
        post("/" + SESSION + "/extend", Map.of("hours", 2, "version", 7), null).expectStatus().isOk()
            .expectBody().jsonPath("$.data.version").isEqualTo(7)
            .jsonPath("$.data.expired").isEqualTo(true)
            .jsonPath("$.data.expiresAt").isEmpty();
        post("/" + SESSION + "/extend", Map.of("hours", 2), null).expectStatus().isBadRequest();
        failWith.set(Status.ALREADY_EXISTS.withDescription("El turno de caja venció"));
        post("/" + SESSION + "/extend", Map.of("hours", 2, "version", 7), null).expectStatus().isEqualTo(409);
    }

    @Test
    void closesForwardingCountAndVersion() {
        post("/" + SESSION + "/close", Map.of("countedCash", "2600.00", "notes", "Faltante", "version", 2), KEY)
            .expectStatus().isOk();
        var request = closed.getFirst();
        assertEquals("2600.00", request.getCountedCash());
        assertEquals(2, request.getVersion());
        assertEquals(KEY, request.getIdempotencyKey());

        post("/" + SESSION + "/close", Map.of("countedCash", "1.00"), KEY).expectStatus().isBadRequest();
        assertEquals(1, closed.size());
    }

    @Test
    void registersACollectionWithItsTenders() {
        post("/" + SESSION + "/collections", collectionBody(), KEY)
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.data.collection.number").isEqualTo("RCJ-000001")
            .jsonPath("$.data.collection.tenders[1].reference").isEqualTo("TRX-1")
            .jsonPath("$.data.invoice.paymentStatus").isEqualTo("PAID")
            .jsonPath("$.data.session.version").isEqualTo(3);

        var request = collected.getFirst();
        assertEquals(2, request.getTendersCount());
        assertEquals(PaymentMethod.PAYMENT_METHOD_CASH, request.getTenders(0).getMethod());
        assertEquals(ACCOUNT, request.getTenders(1).getAccountId());
        assertEquals(2, request.getSessionVersion());
    }

    @Test
    void rejectsMalformedTenders() {
        var unknown = collectionBody();
        unknown.put("tenders", List.of(Map.of("method", "BITCOIN", "amount", "1.00")));
        post("/" + SESSION + "/collections", unknown, KEY).expectStatus().isBadRequest();
        var extra = collectionBody();
        extra.put("tenders", List.of(Map.of("method", "CASH", "amount", "1.00", "paymentId", KEY)));
        post("/" + SESSION + "/collections", extra, KEY).expectStatus().isBadRequest();
        var empty = collectionBody();
        empty.put("tenders", List.of());
        post("/" + SESSION + "/collections", empty, KEY).expectStatus().isBadRequest();
        assertTrue(collected.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.NOT_FOUND.withDescription("No hay un turno de caja abierto"));
        webClient.get().uri("/companies/10/cash-sessions/current").header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();
        failWith.set(Status.ALREADY_EXISTS.withDescription("El turno de caja ya está cerrado"));
        post("/" + SESSION + "/collections", collectionBody(), KEY).expectStatus().isEqualTo(409);
        failWith.set(Status.PERMISSION_DENIED.withDescription("denied"));
        webClient.get().uri("/companies/10/cash-sessions").header("Authorization", TOKEN).exchange()
            .expectStatus().isForbidden();
    }

    private static CashSessionTotals totals() {
        return CashSessionTotals.newBuilder().setCollected("2624.00").setCash("3000.00").setCashChange("376.00")
            .setNetCash("2624.00").setOtherMethods("0.00").setExpectedCash("2624.00").setCount(1)
            .setCashSales("118.00").setCashRefunds("18.00").build();
    }

    private static CashSession session(CashSessionStatus status) {
        return CashSession.newBuilder().setId(SESSION).setNumber("CAJ-000001").setCashierId(KEY)
            .setOpenedBy("Ana Cajera").setOpenedAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000))
            .setExpiresAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800028800))
            .setOpeningFloat("0.00").setStatus(status).setVersion(2).setTotals(totals()).build();
    }

    private final class Backend extends CashSessionServiceGrpc.CashSessionServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        private void reply(StreamObserver<CashSessionResponse> observer, CashSessionStatus status) {
            if (failed(observer)) return;
            observer.onNext(CashSessionResponse.newBuilder().setSession(session(status)).build());
            observer.onCompleted();
        }

        @Override
        public void getCurrentSession(GetCurrentSessionRequest request, StreamObserver<CashSessionResponse> observer) {
            reply(observer, CashSessionStatus.CASH_SESSION_STATUS_OPEN);
        }

        @Override
        public void getSession(GetSessionRequest request, StreamObserver<CashSessionDetailResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(CashSessionDetailResponse.newBuilder()
                .setSession(session(CashSessionStatus.CASH_SESSION_STATUS_OPEN))
                .addSales(CashDocument.newBuilder().setInvoiceId(INVOICE).setNumber("FAC-000002")
                    .setCustomerName("Ana Pérez").setAmount("118.00"))
                .addRefunds(CashDocument.newBuilder().setInvoiceId(INVOICE).setNumber("NC-000001")
                    .setCustomerName("Ana Pérez").setAmount("18.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void openSession(OpenSessionRequest request, StreamObserver<CashSessionResponse> observer) {
            reply(observer, CashSessionStatus.CASH_SESSION_STATUS_OPEN);
        }

        /** Returns the requested version, expired and without a date, to check that they are translated. */
        @Override
        public void extendSession(ExtendSessionRequest request, StreamObserver<CashSessionResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(CashSessionResponse.newBuilder().setSession(session(CashSessionStatus.CASH_SESSION_STATUS_OPEN)
                .toBuilder().setVersion(request.getVersion()).setExpired(true).clearExpiresAt()).build());
            observer.onCompleted();
        }

        @Override
        public void closeSession(CloseSessionRequest request, StreamObserver<CashSessionResponse> observer) {
            closed.add(request);
            reply(observer, CashSessionStatus.CASH_SESSION_STATUS_CLOSED);
        }

        @Override
        public void listSessions(ListSessionsRequest request, StreamObserver<ListSessionsResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListSessionsResponse.newBuilder()
                .addSessions(session(CashSessionStatus.CASH_SESSION_STATUS_CLOSED))
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(1).setTotalPages(1))
                .build());
            observer.onCompleted();
        }

        @Override
        public void registerCollection(RegisterCollectionRequest request,
                StreamObserver<RegisterCollectionResponse> observer) {
            collected.add(request);
            if (failed(observer)) return;
            observer.onNext(RegisterCollectionResponse.newBuilder()
                .setCollection(CashCollection.newBuilder().setId(KEY).setNumber("RCJ-000001")
                    .setInvoiceId(INVOICE).setInvoiceNumber("FAC-000001").setCustomerName("Comercial Duarte SRL")
                    .setReceived("3100.00").setApplied("2624.00").setChange("476.00")
                    .addAllTenders(request.getTendersList())
                    .setCreatedAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000)))
                .setBalance("0.00").setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PAID)
                .setInvoiceVersion(request.getInvoiceVersion() + 1).setTotals(totals())
                .setSessionVersion(request.getSessionVersion() + 1).build());
            observer.onCompleted();
        }
    }
}
