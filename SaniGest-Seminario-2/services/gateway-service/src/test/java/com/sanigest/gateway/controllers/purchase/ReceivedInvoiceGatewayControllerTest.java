package com.sanigest.gateway.controllers.purchase;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.purchasing.ReceivedInvoiceServiceClient;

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
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Received invoices against a simulated gRPC Purchasing Service: translation and form. */
class ReceivedInvoiceGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String ID = "00000000-0000-4000-c000-000100000010";
    private static final String SUPPLIER = "00000000-0000-4000-b000-000000000001";
    private static final String BASE = "/companies/10/received-invoices";

    private final List<Object> requests = Collections.synchronizedList(new ArrayList<>());
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new ReceivedInvoiceGatewayController(
                new ReceivedInvoiceServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec post(String path, Object body) {
        return webClient.post().uri(BASE + path).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri(BASE).exchange().expectStatus().isUnauthorized();
        webClient.get().uri(BASE + "/" + ID).exchange().expectStatus().isUnauthorized();
        webClient.post().uri(BASE + "/simulation").contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of())
            .exchange()
            .expectStatus().isUnauthorized();
        assertTrue(requests.isEmpty());
    }

    @Test
    void listsWithFiltersAndLeavesOutWhatDoesNotExist() {
        webClient.get().uri(BASE + "?status=PENDING&search=sol&page=1&size=5").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.simulated").isEqualTo(true)
            .jsonPath("$.data.totalElements").isEqualTo(1)
            .jsonPath("$.data.items[0].paymentCondition").isEqualTo("CREDIT")
            .jsonPath("$.data.items[0].status").isEqualTo("PENDING")
            .jsonPath("$.data.items[0].taxes.otherTaxes").isEqualTo("5.70")
            .jsonPath("$.data.items[0].supplierId").doesNotExist()
            .jsonPath("$.data.items[0].purchase").doesNotExist()
            .jsonPath("$.data.items[0].respondedAt").doesNotExist();
        assertEquals(ListReceivedInvoicesRequest.newBuilder().setCompanyId(10).setPage(1).setSize(5).setQuery("sol")
            .setStatus(ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_PENDING).build(), requests.getFirst());
        webClient.get().uri(BASE + "?status=pending").header("Authorization", TOKEN).exchange().expectStatus()
            .isBadRequest();
        assertEquals(1, requests.size());
    }

    @Test
    void answersOnlyWithAKnownDecision() {
        post("/" + ID + "/response", Map.of("decision", "REJECTED", "reason", "Duplicada")).expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.status").isEqualTo("REJECTED")
            .jsonPath("$.data.purchase.number").isEqualTo("CMP-000001")
            .jsonPath("$.data.lines[0].unitPrice").isEqualTo("285.00");
        assertEquals("Duplicada", ((RespondReceivedInvoiceRequest) requests.getFirst()).getReason());
        for (var body : List.of(Map.of("decision", "PENDING"), Map.of(), Map.of("decision", "APPROVED", "x", 1))) {
            post("/" + ID + "/response", body).expectStatus().isBadRequest();
        }
        assertEquals(1, requests.size());
    }

    @Test
    void simulatesWithOrWithoutSupplier() {
        post("/simulation", Map.of()).expectStatus().isCreated();
        post("/simulation", Map.of("supplierId", SUPPLIER)).expectStatus().isCreated();
        post("/simulation", Map.of("supplierId", "x")).expectStatus().isBadRequest();
        post("/simulation", Map.of("kind", "LUZ")).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("kind: Value not allowed. Values: SUPPLIES, RESTAURANT, TELECOM");
        post("/simulation", Map.of("kind", "TELECOM")).expectStatus().isCreated();
        assertEquals(SimulatedInvoiceKind.SIMULATED_INVOICE_KIND_TELECOM,
            ((SimulateReceivedInvoiceRequest) requests.removeLast()).getKind());
        assertEquals(List.of("", SUPPLIER),
            requests.stream().map(simulated -> ((SimulateReceivedInvoiceRequest) simulated).getSupplierId()).toList());
    }

    private static ReceivedInvoiceResponse.Builder invoice() {
        return ReceivedInvoiceResponse.newBuilder().setId(ID).setIssuerTaxId("401007551").setIssuerName("Sol SRL")
            .setNcf("E310000000001").setIssueDate("2026-12-20").setPaymentCondition(PaymentCondition.PAYMENT_CONDITION_CREDIT)
            .setSubtotal("285.00").setDiscount("0.00").setItbis("51.30").setTotal("342.00")
            .setTaxes(AddedTaxes.newBuilder().setSelectiveTax("0.00").setOtherTaxes("5.70").setLegalTip("0.00"))
            .setReceivedAt(Timestamp.newBuilder().setSeconds(1))
            .setStatus(ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_PENDING);
    }

    private final class Backend extends ReceivedInvoiceServiceGrpc.ReceivedInvoiceServiceImplBase {
        private <T> void reply(Object request, T response, StreamObserver<T> observer) {
            requests.add(request);
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void listReceivedInvoices(ListReceivedInvoicesRequest simulated,
            StreamObserver<ListReceivedInvoicesResponse> other) {
            reply(simulated, ListReceivedInvoicesResponse.newBuilder().addInvoices(invoice()).setAvailable(true)
                .setSimulated(true)
                .setPage(PageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(1).setTotalPages(1)).build(),
                other);
        }

        @Override
        public void respondReceivedInvoice(RespondReceivedInvoiceRequest simulated,
            StreamObserver<ReceivedInvoiceResponse> other) {
            reply(simulated, invoice().setStatus(simulated.getDecision()).setReason(simulated.getReason())
                .setPurchaseId(ID)
                .setPurchaseNumber("CMP-000001").addLines(ReceivedInvoiceLine.newBuilder().setDescription("Papel")
                    .setQuantity("1").setUnitPrice("285.00").setDiscountPercent("0.00").setItbisRate("18.00")
                    .setTotal("336.30")).build(), other);
        }

        @Override
        public void simulateReceivedInvoice(SimulateReceivedInvoiceRequest simulated,
            StreamObserver<ReceivedInvoiceResponse> other) {
            reply(simulated, invoice().build(), other);
        }
    }
}
