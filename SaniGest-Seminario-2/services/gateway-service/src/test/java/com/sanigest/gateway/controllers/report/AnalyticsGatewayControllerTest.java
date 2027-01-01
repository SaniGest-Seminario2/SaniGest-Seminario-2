package com.sanigest.gateway.controllers.report;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.analytics.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.analytics.AnalyticsServiceClient;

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

/** Analytics against a simulated gRPC Analytics Service: parameters, response form and errors. */
class AnalyticsGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String PRODUCT = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final DateRange RANGE = DateRange.newBuilder().setFrom("2026-12-01").setTo("2026-12-31").build();

    private final List<AnalyticsRangeRequest> ranges = Collections.synchronizedList(new ArrayList<>());
    private final List<TopProductsRequest> tops = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> projected = new AtomicReference<>("81344.00");
    private final AtomicReference<AlertsResponse> alerts = new AtomicReference<>();
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new AnalyticsGatewayController(new AnalyticsServiceClient(channel, Duration.ofSeconds(5))))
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
        for (String path : List.of("summary", "sales/daily", "sales/projection", "purchases/daily",
                "products/top", "alerts")) {
            webClient.get().uri("/companies/10/analytics/" + path).exchange().expectStatus().isUnauthorized();
        }
        assertTrue(ranges.isEmpty());
        assertTrue(tops.isEmpty());
    }

    @Test
    void summaryForwardsTheRange() {
        webClient.get().uri("/companies/10/analytics/summary?from=2026-12-01&to=2026-12-31")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Summary retrieved")
            .jsonPath("$.data.range.from").isEqualTo("2026-12-01")
            .jsonPath("$.data.sales.count").isEqualTo(3)
            .jsonPath("$.data.sales.total").isEqualTo("7872.00")
            .jsonPath("$.data.sales.averageTicket").isEqualTo("2624.00")
            .jsonPath("$.data.purchases.expenses").isEqualTo("1180.00")
            .jsonPath("$.data.net").isEqualTo("5512.00");
        var request = ranges.getFirst();
        assertEquals(10, request.getCompanyId());
        assertEquals("2026-12-01", request.getFrom());
        assertEquals("2026-12-31", request.getTo());
    }

    @Test
    void withoutRangeSendsEmptyDates() {
        webClient.get().uri("/companies/10/analytics/sales/daily").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.days[0].day").isEqualTo("2026-12-20")
            .jsonPath("$.data.days[0].credit").isEqualTo("2624.00");
        assertEquals("", ranges.getFirst().getFrom());
        assertEquals("", ranges.getFirst().getTo());
    }

    @Test
    void salesProjectionIsNullWithoutEnoughHistory() {
        webClient.get().uri("/companies/10/analytics/sales/projection").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Sales forecast retrieved")
            .jsonPath("$.data.month.to").isEqualTo("2026-12-31")
            .jsonPath("$.data.asOf").isEqualTo("2026-12-24")
            .jsonPath("$.data.actual").isEqualTo("62976.00")
            .jsonPath("$.data.projected").isEqualTo("81344.00")
            .jsonPath("$.data.previousMonth").isEqualTo("70000.00")
            .jsonPath("$.data.historyDays").isEqualTo(23);
        projected.set(null);
        webClient.get().uri("/companies/10/analytics/sales/projection").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.actual").isEqualTo("62976.00")
            .jsonPath("$.data.projected").isEmpty();
        webClient.get().uri("/companies/abc/analytics/sales/projection").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
    }

    @Test
    void alertsWithAndWithoutFindings() {
        alerts.set(AlertsResponse.newBuilder().setAsOf("2026-12-24").setSalesEvaluated(true)
            .setSalesDrop(SalesDrop.newBuilder().setPeriod(RANGE).setTotal("700.00").setExpected("1400.00"))
            .setInactiveCustomerCount(12)
            .addInactiveCustomers(InactiveCustomer.newBuilder().setCustomerId(PRODUCT).setLastPurchase("2026-10-31")
                .setDaysSince(54).setUsualIntervalDays(10).setTotal("13120.00"))
            .build());
        webClient.get().uri("/companies/10/analytics/alerts").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Alerts retrieved")
            .jsonPath("$.data.salesDrop.period.from").isEqualTo("2026-12-01")
            .jsonPath("$.data.salesDrop.expected").isEqualTo("1400.00")
            .jsonPath("$.data.inactiveCustomerCount").isEqualTo(12)
            .jsonPath("$.data.inactiveCustomers[0].lastPurchase").isEqualTo("2026-10-31")
            .jsonPath("$.data.inactiveCustomers[0].daysSince").isEqualTo(54)
            .jsonPath("$.data.inactiveCustomers[0].usualIntervalDays").isEqualTo(10);

        alerts.set(AlertsResponse.newBuilder().setAsOf("2026-12-24").build());
        webClient.get().uri("/companies/10/analytics/alerts").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.salesEvaluated").isEqualTo(false)
            .jsonPath("$.data.salesDrop").isEmpty()
            .jsonPath("$.data.inactiveCustomers.length()").isEqualTo(0);
        webClient.get().uri("/companies/abc/analytics/alerts").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
    }

    @Test
    void dailyPurchasesUseDomainNames() {
        webClient.get().uri("/companies/10/analytics/purchases/daily").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.days[0].type").isEqualTo("EXPENSE")
            .jsonPath("$.data.days[0].total").isEqualTo("1180.00");
    }

    @Test
    void topProductsTranslatesFilters() {
        webClient.get().uri("/companies/10/analytics/products/top?limit=5&itemType=PRODUCT&groupVariants=true")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Best-selling products retrieved")
            .jsonPath("$.data.products[0].productId").isEqualTo(PRODUCT)
            .jsonPath("$.data.products[0].itemType").isEqualTo("PRODUCT")
            .jsonPath("$.data.products[0].quantity").isEqualTo("6")
            .jsonPath("$.data.hasVariants").isEqualTo(true);
        assertTrue(tops.getFirst().getGroupVariants());
        assertEquals(5, tops.getFirst().getLimit());
        assertEquals(ItemType.ITEM_TYPE_PRODUCT, tops.getFirst().getItemType());

        webClient.get().uri("/companies/10/analytics/products/top").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk();
        assertFalse(tops.get(1).getGroupVariants());
        assertEquals(0, tops.get(1).getLimit());
        assertEquals(ItemType.ITEM_TYPE_UNSPECIFIED, tops.get(1).getItemType());
    }

    @Test
    void rejectsInvalidShape() {
        for (String query : List.of("limit=0", "limit=51", "limit=abc", "itemType=product", "itemType=OTHER", "groupVariants=yes")) {
            webClient.get().uri("/companies/10/analytics/products/top?" + query).header("Authorization", TOKEN)
                .exchange().expectStatus().isBadRequest();
        }
        webClient.get().uri("/companies/abc/analytics/summary").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(ranges.isEmpty());
        assertTrue(tops.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.PERMISSION_DENIED.withDescription("No tienes permiso para ver los reportes"));
        webClient.get().uri("/companies/10/analytics/summary").header("Authorization", TOKEN).exchange()
            .expectStatus().isForbidden();
        failWith.set(Status.INVALID_ARGUMENT.withDescription("from: rangeFromAfterTo"));
        webClient.get().uri("/companies/10/analytics/summary?from=2026-12-31&to=2026-12-01")
            .header("Authorization", TOKEN)
            .exchange().expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("from: Can’t be after the end date");
        failWith.set(Status.UNAVAILABLE);
        webClient.get().uri("/companies/10/analytics/sales/daily").header("Authorization", TOKEN).exchange()
            .expectStatus().isEqualTo(503);
    }

    private final class Backend extends AnalyticsServiceGrpc.AnalyticsServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void getSummary(AnalyticsRangeRequest request, StreamObserver<SummaryResponse> observer) {
            ranges.add(request);
            if (failed(observer)) return;
            observer.onNext(SummaryResponse.newBuilder().setRange(RANGE)
                .setSales(SalesTotals.newBuilder().setCount(3).setSubtotal("7500.00").setDiscount("600.00")
                    .setItbis("972.00").setTotal("7872.00").setCash("5248.00").setCredit("2624.00")
                    .setAverageTicket("2624.00"))
                .setPurchases(PurchaseTotals.newBuilder().setCount(2).setTotal("2360.00").setPurchases("1180.00")
                    .setExpenses("1180.00").setAssets("0.00"))
                .setNet("5512.00").build());
            observer.onCompleted();
        }

        @Override
        public void getDailySales(AnalyticsRangeRequest request, StreamObserver<DailySalesResponse> observer) {
            ranges.add(request);
            if (failed(observer)) return;
            observer.onNext(DailySalesResponse.newBuilder().setRange(RANGE)
                .addDays(DailySales.newBuilder().setDay("2026-12-20").setCount(2).setTotal("5248.00")
                    .setCash("2624.00").setCredit("2624.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void getSalesProjection(SalesProjectionRequest request,
                StreamObserver<SalesProjectionResponse> observer) {
            if (failed(observer)) return;
            var response = SalesProjectionResponse.newBuilder().setMonth(RANGE).setAsOf("2026-12-24")
                .setActual("62976.00").setPreviousMonth("70000.00").setHistoryDays(23);
            if (projected.get() != null) response.setProjected(projected.get());
            observer.onNext(response.build());
            observer.onCompleted();
        }

        @Override
        public void getAlerts(AlertsRequest request, StreamObserver<AlertsResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(alerts.get());
            observer.onCompleted();
        }

        @Override
        public void getDailyPurchases(AnalyticsRangeRequest request,
                StreamObserver<DailyPurchasesResponse> observer) {
            ranges.add(request);
            if (failed(observer)) return;
            observer.onNext(DailyPurchasesResponse.newBuilder().setRange(RANGE)
                .addDays(DailyPurchases.newBuilder().setDay("2026-12-20").setType(PurchaseType.PURCHASE_TYPE_EXPENSE)
                    .setCount(1).setTotal("1180.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void getTopProducts(TopProductsRequest request, StreamObserver<TopProductsResponse> observer) {
            tops.add(request);
            if (failed(observer)) return;
            observer.onNext(TopProductsResponse.newBuilder().setRange(RANGE).setHasVariants(true)
                .addProducts(TopProduct.newBuilder().setProductId(PRODUCT).setProductName("Resma papel carta")
                    .setItemType(ItemType.ITEM_TYPE_PRODUCT).setQuantity("6").setTotal("6372.00"))
                .build());
            observer.onCompleted();
        }
    }
}
