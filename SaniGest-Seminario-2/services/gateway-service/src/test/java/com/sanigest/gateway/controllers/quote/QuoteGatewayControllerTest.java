package com.sanigest.gateway.controllers.quote;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.QuoteServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** {@code /companies/{companyId}/quotes} against a simulated gRPC Billing Service: form, mapping and errors. */
class QuoteGatewayControllerTest {

    private static final String ID = "00000000-0000-4000-c000-000100000011";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final List<Object> received = Collections.synchronizedList(new ArrayList<>());
    private volatile Status failWith;
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(new Backend())).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
            new QuoteGatewayController(new QuoteServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static Map<String, Object> body() {
        var body = new HashMap<String, Object>();
        body.put("customerId", "3f2504e0-4f89-41d3-9a0c-0305e82c3301");
        body.put("validUntil", "2027-01-15");
        body.put("lines", List.of(Map.of("productId", "7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d", "quantity", "2",
            "unitPrice", "100.00", "itbisRate", "18.00")));
        return body;
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Map<String, Object> body) {
        return webClient.method(method).uri("/companies/10/quotes" + path).header("Authorization", "Bearer t")
            .header("Idempotency-Key", KEY).contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/quotes").exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void createsAndMapsTheResponse() {
        send(HttpMethod.POST, "", body()).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.number").isEqualTo("COT-000001")
            .jsonPath("$.data.status").isEqualTo("OPEN")
            .jsonPath("$.data.customerTaxId").isEmpty()
            .jsonPath("$.data.invoice").isEmpty()
            .jsonPath("$.data.totals.total").isEqualTo("236.00");
        var request = (CreateQuoteRequest) received.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals(10, request.getQuote().getCompanyId());
        assertEquals("2", request.getQuote().getLines(0).getQuantity());
    }

    @Test
    void rejectsUnknownPropertiesAndAMissingKeyWithoutCallingTheService() {
        var body = body();
        body.put("status", "OPEN");
        send(HttpMethod.POST, "", body).expectStatus().isBadRequest();
        body = body();
        body.put("lines", List.of(Map.of("productId", "x", "quantity", "1", "lot", "MAY"))); // only an invoice takes goods out
        send(HttpMethod.POST, "", body).expectStatus().isBadRequest();
        webClient.post().uri("/companies/10/quotes").header("Authorization", "Bearer t").bodyValue(body()).exchange()
            .expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void convertsAndReturnsTheInvoice() {
        send(HttpMethod.POST, "/" + ID + "/invoice", Map.of("version", 3)).expectStatus().isOk().expectBody()
            .jsonPath("$.data.status").isEqualTo("INVOICED")
            .jsonPath("$.data.invoice.number").isEqualTo("FAC-000007");
        assertEquals(3, ((ConvertQuoteRequest) received.getFirst()).getVersion());

        failWith = Status.ALREADY_EXISTS.withDescription("La cotización venció");
        send(HttpMethod.POST, "/" + ID + "/invoice", Map.of("version", 3)).expectStatus().isEqualTo(409);
    }

    @Test
    void theUserOnlyChoosesOpenOrRejected() {
        send(HttpMethod.PUT, "/" + ID + "/status", Map.of("version", 0, "status", "INVOICED")).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
        send(HttpMethod.PUT, "/" + ID + "/status", Map.of("version", 0, "status", "REJECTED")).expectStatus().isOk();
        assertEquals(QuoteStatus.QUOTE_STATUS_REJECTED, ((ChangeQuoteStatusRequest) received.getFirst()).getStatus());
    }

    @Test
    void listsWithFilters() {
        webClient.get().uri("/companies/10/quotes?status=EXPIRED&search=duarte").header("Authorization", "Bearer t")
            .exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].status").isEqualTo("EXPIRED")
            .jsonPath("$.data.totalElements").isEqualTo(1);
        var request = (ListQuotesRequest) received.getFirst();
        assertEquals(QuoteStatus.QUOTE_STATUS_EXPIRED, request.getStatus());
        assertEquals("duarte", request.getQuery());
    }

    private final class Backend extends QuoteServiceGrpc.QuoteServiceImplBase {

        private QuoteResponse.Builder quote(QuoteStatus status) {
            return QuoteResponse.newBuilder().setId(ID).setCompanyId(10).setNumber("COT-000001").setStatus(status)
                .setCustomerName("Comercial Duarte").setIssueDate("2026-12-20").setValidUntil("2027-01-15")
                .setSubtotal("200.00").setDiscount("0.00").setItbis("36.00").setTotal("236.00");
        }

        private <T> void reply(Object request, T response, StreamObserver<T> observer) {
            received.add(request);
            if (failWith != null) {
                observer.onError(failWith.asRuntimeException());
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void createQuote(CreateQuoteRequest request, StreamObserver<QuoteResponse> observer) {
            reply(request, quote(QuoteStatus.QUOTE_STATUS_OPEN).build(), observer);
        }

        @Override
        public void changeQuoteStatus(ChangeQuoteStatusRequest request, StreamObserver<QuoteResponse> observer) {
            reply(request, quote(request.getStatus()).build(), observer);
        }

        @Override
        public void convertQuote(ConvertQuoteRequest request, StreamObserver<QuoteResponse> observer) {
            reply(request, quote(QuoteStatus.QUOTE_STATUS_INVOICED).setInvoiceId(ID).setInvoiceNumber("FAC-000007").build(),
                observer);
        }

        @Override
        public void listQuotes(ListQuotesRequest request, StreamObserver<ListQuotesResponse> observer) {
            reply(request, ListQuotesResponse.newBuilder().addQuotes(QuoteSummary.newBuilder().setId(ID)
                .setNumber("COT-000001").setStatus(request.getStatus()).setCustomerName("Comercial Duarte")
                .setIssueDate("2026-12-20").setValidUntil("2026-12-21").setTotal("236.00"))
                .setPage(InvoicePageInfo.newBuilder().setSize(20).setTotalElements(1).setTotalPages(1)).build(), observer);
        }
    }
}
