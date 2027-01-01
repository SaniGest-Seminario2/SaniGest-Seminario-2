package com.sanigest.gateway.controllers.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.billing.v1.CountedAmount;
import com.sanigest.contract.billing.v1.IncomeTotal;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SalesTaxReportServiceGrpc;
import com.sanigest.contract.billing.v1.SaveIt1DraftRequest;
import com.sanigest.contract.purchasing.v1.ItbisSplit;
import com.sanigest.contract.purchasing.v1.PurchaseTaxReportServiceGrpc;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.contract.purchasing.v1.WithheldIt1;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.SalesTaxReportServiceClient;
import com.sanigest.grpc.purchasing.PurchaseTaxReportServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The IT-1 draft against simulated gRPC Billing and Purchasing: form, translation and errors. */
class It1GatewayControllerTest {

    private final AtomicReference<SaveIt1DraftRequest> saved = new AtomicReference<>();

    private GrpcServer billing;
    private GrpcServer purchasing;
    private GrpcClient billingChannel;
    private GrpcClient purchasingChannel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        billing = new GrpcServer(0, InsecureServerCredentials.create(), new Sales()).start();
        purchasing = new GrpcServer(0, InsecureServerCredentials.create(), new Purchases()).start();
        billingChannel = new GrpcClient("localhost:" + billing.port(), InsecureChannelCredentials.create());
        purchasingChannel = new GrpcClient("localhost:" + purchasing.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new It1GatewayController(
                new SalesTaxReportServiceClient(billingChannel, Duration.ofSeconds(5)),
                new PurchaseTaxReportServiceClient(purchasingChannel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter()).build();
    }

    @AfterEach
    void stop() {
        billingChannel.close();
        purchasingChannel.close();
        billing.close();
        purchasing.close();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/companies/10/reports/it1" + path).header("Authorization", "Bearer t").exchange();
    }

    @Test
    void theSalesAreTranslatedAndWhatIsMissingIsNull() {
        get("/sales?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.data.fiscalCredit.count").isEqualTo(3)
            .jsonPath("$.data.income[0].incomeType").isEqualTo("RENTAL")
            .jsonPath("$.data.taxed18").isEqualTo("1000.00")
            .jsonPath("$.data.draft").isEmpty()
            .jsonPath("$.data.carriedCredit").isEmpty();
        get("/sales?month=2026-12").expectStatus().isOk().expectBody()
            .jsonPath("$.data.draft.previousCredit").isEqualTo("5.00")
            .jsonPath("$.data.carriedCredit").isEqualTo("7.00");
    }

    @Test
    void thePurchasesAreTranslated() {
        get("/purchases?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.data.deductible.goods").isEqualTo("180.00")
            .jsonPath("$.data.withheld.companiesPartial").isEqualTo("54.00");
    }

    @Test
    void theDraftIsSavedWithoutItsMissingAmounts() {
        webClient.put().uri("/companies/10/reports/it1/draft?month=2026-11").header("Authorization", "Bearer t")
            .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"cardWithheld\":\"20.00\",\"adjustmentCount\":2}")
            .exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("IT-1 draft saved")
            .jsonPath("$.data.savedAt").isEqualTo("2026-12-01T00:00:00Z");
        assertEquals("2026-11", saved.get().getMonth());
        assertEquals("20.00", saved.get().getDraft().getCardWithheld());
        assertEquals(2, saved.get().getDraft().getAdjustmentCount());
        assertTrue(saved.get().getDraft().getCompensable().isEmpty());
    }

    @Test
    void theMonthTheTokenAndTheErrorsOfTheService() {
        get("/sales").expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("month: Required");
        webClient.get().uri("/companies/10/reports/it1/purchases?month=2026-11").exchange().expectStatus()
            .isUnauthorized();
        get("/purchases?month=2030-01").expectStatus().isForbidden();
    }

    private final class Sales extends SalesTaxReportServiceGrpc.SalesTaxReportServiceImplBase {

        @Override
        public void getSalesIt1(SalesTaxReportRequest request, StreamObserver<SalesIt1Response> observer) {
            var response = SalesIt1Response.newBuilder().setMonth(request.getMonth())
                .setFiscalCredit(CountedAmount.newBuilder().setCount(3).setAmount("1000.00")).setTaxed18("1000.00")
                .setSpecialRegime(CountedAmount.newBuilder().setCount(2).setAmount("300.00")).setExemptByDestination("300.00")
                .addIncome(IncomeTotal.newBuilder().setIncomeType(IncomeType.INCOME_TYPE_RENTAL).setAmount("1000.00"));
            if (request.getMonth().equals("2026-12")) {
                response.setDraft(It1Draft.newBuilder().setPreviousCredit("5.00")).setCarriedCredit("7.00");
            }
            observer.onNext(response.build());
            observer.onCompleted();
        }

        @Override
        public void saveIt1Draft(SaveIt1DraftRequest request, StreamObserver<It1Draft> observer) {
            saved.set(request);
            observer.onNext(request.getDraft().toBuilder().setSavedAt("2026-12-01T00:00:00Z").build());
            observer.onCompleted();
        }
    }

    private static final class Purchases extends PurchaseTaxReportServiceGrpc.PurchaseTaxReportServiceImplBase {

        @Override
        public void getPurchasesIt1(Purchases606Request request, StreamObserver<PurchasesIt1Response> observer) {
            if (request.getMonth().startsWith("2030")) {
                observer.onError(Status.PERMISSION_DENIED.withDescription("x").asRuntimeException());
                return;
            }
            observer.onNext(PurchasesIt1Response.newBuilder().setMonth(request.getMonth())
                .setDeductible(ItbisSplit.newBuilder().setGoods("180.00").setServices("0.00"))
                .setWithheld(WithheldIt1.newBuilder().setCompaniesPartial("54.00")).build());
            observer.onCompleted();
        }
    }
}
