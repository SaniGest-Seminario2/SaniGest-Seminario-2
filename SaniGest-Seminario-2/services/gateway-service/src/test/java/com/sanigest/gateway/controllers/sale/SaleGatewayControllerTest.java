package com.sanigest.gateway.controllers.sale;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.SaleServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Sales against a simulated gRPC Billing Service: filters, form of the response and errors. */
class SaleGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String INVOICE = "00000000-0000-4000-c000-000100000011";
    private static final String CUSTOMER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";

    private final List<ListSalesRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<GetSaleRequest> read = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new SaleGatewayController(new SaleServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/sales").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/companies/10/sales/" + INVOICE).exchange().expectStatus().isUnauthorized();
        assertTrue(listed.isEmpty());
        assertTrue(read.isEmpty());
    }

    @Test
    void listsTranslatingFiltersAndSummary() {
        webClient.get().uri("/companies/10/sales?search=duarte&from=2026-12-01&to=2026-12-31&paymentCondition=CREDIT"
                + "&paymentStatus=PARTIAL&customerId=" + CUSTOMER + "&sort=-total&page=1&size=100")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Sales retrieved")
            .jsonPath("$.data.items[0].invoiceId").isEqualTo(INVOICE)
            .jsonPath("$.data.items[0].number").isEqualTo("FAC-000001")
            .jsonPath("$.data.items[0].receiptType").isEqualTo("CREDITO_FISCAL")
            .jsonPath("$.data.items[0].paymentCondition").isEqualTo("CREDIT")
            .jsonPath("$.data.items[0].paymentStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.items[0].collected").isEqualTo("1000.00")
            .jsonPath("$.data.summary.total").isEqualTo("7872.00")
            .jsonPath("$.data.summary.cash").isEqualTo("2624.00")
            .jsonPath("$.data.summary.credit").isEqualTo("5248.00")
            .jsonPath("$.data.summary.count").isEqualTo(3)
            .jsonPath("$.data.summary.averageTicket").isEqualTo("2624.00")
            .jsonPath("$.data.summary.outstanding").isEqualTo("4248.00")
            .jsonPath("$.data.totalElements").isEqualTo(3);

        var request = listed.getFirst();
        assertEquals(10, request.getCompanyId());
        assertEquals("duarte", request.getQuery());
        assertEquals("2026-12-01", request.getFrom());
        assertEquals("2026-12-31", request.getTo());
        assertEquals(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT, request.getPaymentCondition());
        assertEquals(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PARTIAL, request.getPaymentStatus());
        assertEquals(CUSTOMER, request.getCustomerId());
        assertEquals(SaleSort.SALE_SORT_TOTAL_DESC, request.getSort());
        assertEquals(1, request.getPage());
        assertEquals(100, request.getSize());
    }

    @Test
    void withoutFiltersSendsDefaults() {
        webClient.get().uri("/companies/10/sales").header("Authorization", TOKEN).exchange().expectStatus().isOk();
        var request = listed.getFirst();
        assertEquals(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED, request.getPaymentCondition());
        assertEquals(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED, request.getPaymentStatus());
        assertEquals(SaleSort.SALE_SORT_UNSPECIFIED, request.getSort());
        assertEquals(0, request.getSize());
    }

    @Test
    void rejectsInvalidShape() {
        for (String query : List.of("paymentCondition=credit", "paymentStatus=DRAFT", "sort=total", "size=101",
                "page=-1", "customerId=abc", "search=" + "x".repeat(101))) {
            webClient.get().uri("/companies/10/sales?" + query).header("Authorization", TOKEN).exchange()
                .expectStatus().isBadRequest();
        }
        webClient.get().uri("/companies/abc/sales").header("Authorization", TOKEN).exchange().expectStatus()
            .isBadRequest();
        assertTrue(listed.isEmpty());
    }

    @Test
    void readsASale() {
        webClient.get().uri("/companies/10/sales/" + INVOICE).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Sale retrieved")
            .jsonPath("$.data.number").isEqualTo("FAC-000001")
            .jsonPath("$.data.ncf").isEqualTo("B0100000001")
            .jsonPath("$.data.balance").isEqualTo("1624.00");
        assertEquals(INVOICE, read.getFirst().getInvoiceId());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.NOT_FOUND.withDescription("The sale does not exist in the company"));
        webClient.get().uri("/companies/10/sales/" + INVOICE).header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();
        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permiso"));
        webClient.get().uri("/companies/10/sales").header("Authorization", TOKEN).exchange()
            .expectStatus().isForbidden();
        failWith.set(Status.INVALID_ARGUMENT.withDescription("from: fromAfterTo"));
        webClient.get().uri("/companies/10/sales?from=2026-12-31&to=2026-12-01").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isBadRequest();
    }

    private static SaleSummary sale() {
        return SaleSummary.newBuilder().setInvoiceId(INVOICE).setNumber("FAC-000001").setNcf("B0100000001")
            .setReceiptType(InvoiceReceiptType.INVOICE_RECEIPT_TYPE_CREDITO_FISCAL).setCustomerId(CUSTOMER)
            .setCustomerName("Comercial Duarte SRL").setIssueDate("2026-12-20")
            .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT).setTotal("2624.00")
            .setCollected("1000.00").setBalance("1624.00")
            .setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PARTIAL).build();
    }

    private final class Backend extends SaleServiceGrpc.SaleServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void listSales(ListSalesRequest request, StreamObserver<ListSalesResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListSalesResponse.newBuilder().addSales(sale())
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(3).setTotalPages(1))
                .setSummary(SaleTotals.newBuilder().setTotal("7872.00").setCash("2624.00").setCredit("5248.00")
                    .setCount(3).setAverageTicket("2624.00").setOutstanding("4248.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void getSale(GetSaleRequest request, StreamObserver<SaleResponse> observer) {
            read.add(request);
            if (failed(observer)) return;
            observer.onNext(SaleResponse.newBuilder().setSale(sale()).build());
            observer.onCompleted();
        }
    }
}
