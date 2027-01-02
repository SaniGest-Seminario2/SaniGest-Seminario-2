package com.sanigest.gateway.controllers.invoice;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.RecurringInvoiceServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerInterceptors;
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

/** {@code /companies/{companyId}/recurring-invoices} against a simulated gRPC Billing Service: form and mapping. */
class RecurringInvoiceGatewayControllerTest {

    private static final String ID = "00000000-0000-4000-c000-000100000011";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final List<Object> received = Collections.synchronizedList(new ArrayList<>());
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(new Backend())).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new RecurringInvoiceGatewayController(
            new RecurringInvoiceServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static Map<String, Object> body() {
        var body = new HashMap<String, Object>();
        body.put("customerId", "3f2504e0-4f89-41d3-9a0c-0305e82c3301");
        body.put("frequency", "QUARTERLY");
        body.put("nextDate", "2027-01-15");
        body.put("creditDays", 30);
        body.put("incomeType", "RENTAL");
        body.put("lines", List.of(Map.of("productId", "7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d", "quantity", "1",
            "unitPrice", "200.00", "itbisRate", "18.00")));
        return body;
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Map<String, Object> body) {
        return webClient.method(method).uri("/companies/10/recurring-invoices" + path)
            .header("Authorization", "Bearer t")
            .header("Idempotency-Key", KEY).contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/recurring-invoices").exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void createsAndMapsTheResponse() {
        send(HttpMethod.POST, "", body()).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.status").isEqualTo("ACTIVE")
            .jsonPath("$.data.frequency").isEqualTo("QUARTERLY")
            .jsonPath("$.data.nextDate").isEqualTo("2027-01-15")
            .jsonPath("$.data.endDate").isEmpty()
            .jsonPath("$.data.creditDays").isEqualTo(30)
            .jsonPath("$.data.incomeType").isEqualTo("RENTAL")
            .jsonPath("$.data.lastInvoice.number").isEqualTo("FAC-000007")
            .jsonPath("$.data.totals.total").isEqualTo("236.00");
        var request = (CreateRecurringInvoiceRequest) received.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals("", request.getRecurringInvoice().getEndDate());
        assertEquals(1, request.getRecurringInvoice().getLinesCount());
        assertEquals(IncomeType.INCOME_TYPE_RENTAL, request.getRecurringInvoice().getIncomeType());
    }

    @Test
    void rejectsAWrongShapeWithoutCallingTheService() {
        for (var wrong : List.<Map.Entry<String, Object>>of(Map.entry("frequency", "WEEKLY"), Map.entry("creditDays", "30"),
                Map.entry("status", "ACTIVE"))) {
            var body = body();
            body.put(wrong.getKey(), wrong.getValue());
            send(HttpMethod.POST, "", body).expectStatus().isBadRequest();
        }
        send(HttpMethod.PUT, "/" + ID, body()).expectStatus().isBadRequest();
        send(HttpMethod.PUT, "/" + ID + "/status", Map.of("version", 0, "status", "FINISHED")).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void pausesAndListsWithFilters() {
        send(HttpMethod.PUT, "/" + ID + "/status", Map.of("version", 2, "status", "PAUSED")).expectStatus().isOk();
        assertEquals(RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_PAUSED,
            ((ChangeRecurringInvoiceStatusRequest) received.getFirst()).getStatus());

        webClient.get().uri("/companies/10/recurring-invoices?status=FINISHED&search=duarte")
            .header("Authorization", "Bearer t")
            .exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data.items[0].status").isEqualTo("FINISHED")
            .jsonPath("$.data.items[0].nextDate").isEmpty()
            .jsonPath("$.data.totalElements").isEqualTo(1);
        assertEquals("duarte", ((ListRecurringInvoicesRequest) received.getLast()).getQuery());
    }

    private final class Backend extends RecurringInvoiceServiceGrpc.RecurringInvoiceServiceImplBase {

        private RecurringInvoiceResponse recurring(RecurringInvoiceStatus status) {
            return RecurringInvoiceResponse.newBuilder().setId(ID).setCompanyId(10).setStatus(status)
                .setCustomerName("Comercial Duarte").setFrequency(RecurrenceFrequency.RECURRENCE_FREQUENCY_QUARTERLY)
                .setNextDate("2027-01-15").setCreditDays(30).setSubtotal("200.00").setDiscount("0.00").setItbis("36.00")
                .setTotal("236.00").setLastInvoiceId(ID).setLastInvoiceNumber("FAC-000007")
                .setIncomeType(IncomeType.INCOME_TYPE_RENTAL).build();
        }

        private <T> void reply(Object request, T response, StreamObserver<T> observer) {
            received.add(request);
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void createRecurringInvoice(CreateRecurringInvoiceRequest request,
                StreamObserver<RecurringInvoiceResponse> observer) {
            reply(request, recurring(RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_ACTIVE), observer);
        }

        @Override
        public void changeRecurringInvoiceStatus(ChangeRecurringInvoiceStatusRequest request,
                StreamObserver<RecurringInvoiceResponse> observer) {
            reply(request, recurring(request.getStatus()), observer);
        }

        @Override
        public void listRecurringInvoices(ListRecurringInvoicesRequest request,
                StreamObserver<ListRecurringInvoicesResponse> observer) {
            reply(request, ListRecurringInvoicesResponse.newBuilder().addRecurringInvoices(RecurringInvoiceSummary.newBuilder()
                .setId(ID).setStatus(request.getStatus()).setCustomerName("Comercial Duarte").setTotal("236.00")
                .setFrequency(RecurrenceFrequency.RECURRENCE_FREQUENCY_MONTHLY))
                .setPage(InvoicePageInfo.newBuilder().setSize(20).setTotalElements(1).setTotalPages(1)).build(), observer);
        }
    }
}
