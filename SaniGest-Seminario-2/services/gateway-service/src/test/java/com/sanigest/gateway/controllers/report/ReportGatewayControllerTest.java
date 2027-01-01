package com.sanigest.gateway.controllers.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.AnalyticsServiceGrpc;
import com.sanigest.contract.analytics.v1.DateRange;
import com.sanigest.contract.analytics.v1.ExpenseTotal;
import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.billing.v1.CashFlowActivity;
import com.sanigest.contract.billing.v1.CashFlowLine;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementServiceGrpc;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.analytics.AnalyticsServiceClient;
import com.sanigest.grpc.billing.MovementServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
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

/** Reports against simulated gRPC Analytics and Billing: how they are composed, ranges and errors from either of the two. */
class ReportGatewayControllerTest {

    private static final String RANGE = "?from=2026-12-01&to=2026-12-31";

    private final List<AnalyticsRangeRequest> statements = Collections.synchronizedList(new ArrayList<>());
    private final List<CashFlowRequest> flows = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<CashFlowResponse> flow = new AtomicReference<>();
    private final AtomicReference<Status> analyticsFails = new AtomicReference<>();
    private final AtomicReference<Status> billingFails = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        flow.set(CashFlowResponse.newBuilder()
            .addLines(line("OPERATING", "INCOME", "CUSTOMER_PAYMENT", "300.00", false))
            .addLines(line("OPERATING", "INCOME", "BANK_INTEREST", "5.00", true))
            .addLines(line("OPERATING", "EXPENSE", "RENT", "1120.00", false))
            .addLines(line("OPERATING", "EXPENSE", "BANK_FEES", "20.50", true))
            .addLines(line("OPERATING", "EXPENSE", "TAX_PAYMENT", "100.00", true))
            .addLines(line("INVESTING", "EXPENSE", "FURNITURE", "700.00", false))
            .addLines(line("FINANCING", "INCOME", "LOAN_RECEIVED", "900.00", true))
            .addLines(line("FINANCING", "EXPENSE", "OWNER_WITHDRAWAL", "40.00", true))
            .setOpeningBalance("1000.00").setClosingBalance("324.50").build());
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Analytics(), new Billing()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new ReportGatewayController(
                new AnalyticsServiceClient(channel, Duration.ofSeconds(5)),
                new MovementServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static CashFlowLine line(String activity, String type, String category, String total, boolean manual) {
        return CashFlowLine.newBuilder().setActivity(CashFlowActivity.valueOf("CASH_FLOW_ACTIVITY_" + activity))
            .setType(MovementType.valueOf("MOVEMENT_TYPE_" + type)).setCategory(MovementCategory.valueOf("MOVEMENT_CATEGORY_" + category)).setTotal(total)
            .setManual(manual).build();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/companies/10/reports/" + path).header("Authorization", "Bearer t").exchange();
    }

    /** Nor the payment of taxes: it is money that was owed, not an expense of the period. */
    @Test
    void theIncomeStatementAddsOnlyManualOperatingMovements() {
        get("income-statement" + RANGE).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Income statement retrieved")
            .jsonPath("$.data.range.to").isEqualTo("2026-12-31")
            .jsonPath("$.data.netSales").isEqualTo("6900.00")
            .jsonPath("$.data.costOfSales").isEqualTo("450.00")
            .jsonPath("$.data.expenses[0].category").isEqualTo("RENT")
            .jsonPath("$.data.operatingProfit").isEqualTo("5050.00")
            .jsonPath("$.data.otherIncome.length()").isEqualTo(1)
            .jsonPath("$.data.otherIncome[0].category").isEqualTo("BANK_INTEREST")
            .jsonPath("$.data.totalOtherIncome").isEqualTo("5.00")
            .jsonPath("$.data.otherExpenses.length()").isEqualTo(1)
            .jsonPath("$.data.totalOtherExpenses").isEqualTo("20.50")
            .jsonPath("$.data.profitBeforeTax").isEqualTo("5034.50")
            .jsonPath("$.data.uncosted.sales").isEqualTo("1800.00")
            .jsonPath("$.data.uncosted.products").isEqualTo(1);
        assertEquals(10, statements.getFirst().getCompanyId());
        assertEquals("2026-12-01", statements.getFirst().getFrom());
        assertEquals("2026-12-01", flows.getFirst().getFrom());
        assertEquals("2026-12-31", flows.getFirst().getTo());
    }

    @Test
    void theCashFlowTotalsEachActivity() {
        get("cash-flow" + RANGE).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Cash flow retrieved")
            .jsonPath("$.data.range.from").isEqualTo("2026-12-01")
            .jsonPath("$.data.operating.income.length()").isEqualTo(2)
            .jsonPath("$.data.operating.totalIncome").isEqualTo("305.00")
            .jsonPath("$.data.operating.net").isEqualTo("-935.50")
            .jsonPath("$.data.investing.income.length()").isEqualTo(0)
            .jsonPath("$.data.investing.net").isEqualTo("-700.00")
            .jsonPath("$.data.financing.net").isEqualTo("860.00")
            .jsonPath("$.data.net").isEqualTo("-775.50")
            .jsonPath("$.data.openingBalance").isEqualTo("1000.00")
            .jsonPath("$.data.closingBalance").isEqualTo("324.50");
        assertTrue(statements.isEmpty());

        flow.set(CashFlowResponse.getDefaultInstance());
        get("cash-flow" + RANGE).expectStatus().isOk().expectBody()
            .jsonPath("$.data.net").isEqualTo("0.00")
            .jsonPath("$.data.openingBalance").isEmpty();
    }

    @Test
    void anUnknownLineIsNeverDroppedSilently() {
        flow.set(CashFlowResponse.newBuilder().addLines(CashFlowLine.newBuilder().setActivityValue(9)
            .setType(MovementType.MOVEMENT_TYPE_INCOME).setCategory(MovementCategory.MOVEMENT_CATEGORY_RENT).setTotal("1.00")).build());
        get("cash-flow" + RANGE).expectStatus().is5xxServerError();
        get("income-statement" + RANGE).expectStatus().is5xxServerError();
    }

    @Test
    void requiresAuthorizationCompanyAndRange() {
        for (String path : List.of("income-statement", "cash-flow")) {
            webClient.get().uri("/companies/10/reports/" + path + RANGE).exchange().expectStatus().isUnauthorized();
            get(path).expectStatus().isBadRequest();
            get(path + "?from=2026-12-01").expectStatus().isBadRequest();
            webClient.get().uri("/companies/abc/reports/" + path + RANGE).header("Authorization", "Bearer t").exchange()
                .expectStatus().isBadRequest();
        }
        assertTrue(statements.isEmpty());
        assertTrue(flows.isEmpty());
    }

    @Test
    void anErrorFromEitherServiceIsTheAnswer() {
        billingFails.set(Status.PERMISSION_DENIED.withDescription("Sin permiso"));
        get("income-statement" + RANGE).expectStatus().isForbidden();
        get("cash-flow" + RANGE).expectStatus().isForbidden();

        flows.clear();
        analyticsFails.set(Status.INVALID_ARGUMENT.withDescription("rangeTooLong(days=366)"));
        get("income-statement" + RANGE).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("The range can’t be longer than 366 days");
        assertTrue(flows.isEmpty());
    }

    private final class Analytics extends AnalyticsServiceGrpc.AnalyticsServiceImplBase {
        @Override
        public void getIncomeStatement(AnalyticsRangeRequest request,
                StreamObserver<IncomeStatementResponse> observer) {
            statements.add(request);
            if (analyticsFails.get() != null) {
                observer.onError(analyticsFails.get().asRuntimeException());
                return;
            }
            observer.onNext(IncomeStatementResponse.newBuilder()
                .setRange(DateRange.newBuilder().setFrom(request.getFrom()).setTo(request.getTo()))
                .setSales("7500.00").setDiscounts("600.00").setNetSales("6900.00").setCostOfSales("450.00")
                .setGrossProfit("6450.00").addExpenses(ExpenseTotal.newBuilder().setCategory("RENT").setTotal("1400.00"))
                .setTotalExpenses("1400.00").setOperatingProfit("5050.00").setUncostedSales("1800.00")
                .setUncostedProducts(1).build());
            observer.onCompleted();
        }
    }

    private final class Billing extends MovementServiceGrpc.MovementServiceImplBase {
        @Override
        public void getCashFlow(CashFlowRequest request, StreamObserver<CashFlowResponse> observer) {
            flows.add(request);
            if (billingFails.get() != null) {
                observer.onError(billingFails.get().asRuntimeException());
                return;
            }
            observer.onNext(flow.get());
            observer.onCompleted();
        }
    }
}
