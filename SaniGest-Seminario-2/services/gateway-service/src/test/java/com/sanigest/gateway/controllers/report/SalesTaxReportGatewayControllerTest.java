package com.sanigest.gateway.controllers.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.billing.v1.ConsumerSummary607;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.PaymentForms607;
import com.sanigest.contract.billing.v1.Problem607;
import com.sanigest.contract.billing.v1.Row607;
import com.sanigest.contract.billing.v1.Row607Kind;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SalesTaxReportServiceGrpc;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.contract.billing.v1.VoidedRange608;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.SalesTaxReportServiceClient;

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

/** The 607 and the 608 against a simulated gRPC Billing: form, translation and errors. */
class SalesTaxReportGatewayControllerTest {

    /** More than the 4 MiB that gRPC receives by default. */
    private static final String LARGE = "x".repeat(5 * 1024 * 1024);

    private final List<SalesTaxReportRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> fails = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Reports()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new SalesTaxReportGatewayController(
                new SalesTaxReportServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter()).configureClient()
            .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(16 * 1024 * 1024)).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/companies/10/reports" + path).header("Authorization", "Bearer t").exchange();
    }

    @Test
    void the607IsTranslatedAndMissingDataIsNull() {
        get("/607?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Form 607 retrieved")
            .jsonPath("$.data.taxId").isEqualTo("401007551")
            .jsonPath("$.data.rows[0].kind").isEqualTo("CREDIT_NOTE")
            .jsonPath("$.data.rows[0].taxId").isEmpty()
            .jsonPath("$.data.rows[0].withheldOn").isEmpty()
            .jsonPath("$.data.rows[0].modifiedNcf").isEqualTo("E310000000001")
            .jsonPath("$.data.rows[0].paymentForms.credit").isEqualTo("118.00")
            .jsonPath("$.data.rows[0].incomeType").isEqualTo("RENTAL")
            .jsonPath("$.data.rows[0].taxes.legalTip").isEqualTo("10.00")
            .jsonPath("$.data.rows[0].problems[0]").isEqualTo("MODIFIED_NCF")
            .jsonPath("$.data.totals.invoiced").isEqualTo("-100.00")
            .jsonPath("$.data.consumer.count").isEqualTo(3)
            .jsonPath("$.data.consumer.paymentForms.cash").isEqualTo("590.00")
            .jsonPath("$.data.electronic").isEqualTo(4)
            .jsonPath("$.data.withheld.isr").isEqualTo("20.00");
        assertEquals(10, requests.getFirst().getCompanyId());
        assertEquals("2026-11", requests.getFirst().getMonth());
    }

    @Test
    void the608ShowsTheVoidsWithoutType() {
        get("/608?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.data.records").isEqualTo(2)
            .jsonPath("$.data.ranges[0].dgiiType").isEqualTo("10")
            .jsonPath("$.data.ranges[0].to").isEqualTo(2)
            .jsonPath("$.data.ranges[1].dgiiType").isEmpty();
    }

    @Test
    void theFilesTravelInTheBody() {
        get("/607/file?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("607 file generated")
            .jsonPath("$.data.content").isEqualTo(LARGE);
        get("/608/file?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.data.fileName").isEqualTo("DGII_F_608_401007551_202611.TXT")
            .jsonPath("$.data.content").isEqualTo("608|401007551|202611|1\r\nfila")
            .jsonPath("$.data.records").isEqualTo(1);
    }

    @Test
    void theMonthAndTheTokenAreRequired() {
        for (var path : List.of("/607", "/607/file", "/608", "/608/file")) {
            get(path).expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("month: Required");
            webClient.get().uri("/companies/10/reports" + path + "?month=2026-11").exchange().expectStatus()
                .isUnauthorized();
        }
        assertTrue(requests.isEmpty());
    }

    @Test
    void theErrorsOfTheServiceArePropagated() {
        fails.set(Status.INVALID_ARGUMENT.withDescription("month: futureMonth"));
        get("/607?month=2030-01").expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("month: Can’t be a future month");
        fails.set(Status.PERMISSION_DENIED.withDescription("x"));
        get("/608/file?month=2026-11").expectStatus().isForbidden();
    }

    private final class Reports extends SalesTaxReportServiceGrpc.SalesTaxReportServiceImplBase {

        @Override
        public void getSales607(SalesTaxReportRequest request, StreamObserver<Sales607Response> observer) {
            reply(request, observer, Sales607Response.newBuilder().setMonth(request.getMonth()).setTaxId("401007551")
                .addRows(Row607.newBuilder().setKind(Row607Kind.ROW_607_KIND_CREDIT_NOTE).setModifiedNcf("E310000000001")
                    .setIncomeType(IncomeType.INCOME_TYPE_RENTAL).setTaxes(SaleTaxes.newBuilder().setLegalTip("10.00"))
                    .setPaymentForms(PaymentForms607.newBuilder().setCredit("118.00"))
                    .addProblems(Problem607.PROBLEM_607_MODIFIED_NCF))
                .setInvoiced("-100.00").setElectronic(4).setAllIsrWithheld("20.00")
                .setConsumer(ConsumerSummary607.newBuilder().setCount(3)
                    .setPaymentForms(PaymentForms607.newBuilder().setCash("590.00")))
                .build());
        }

        @Override
        public void exportSales607(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
            reply(request, observer, SalesTaxReportFileResponse.newBuilder().setContent(LARGE).setRecords(1).build());
        }

        @Override
        public void getVoided608(SalesTaxReportRequest request, StreamObserver<Voided608Response> observer) {
            reply(request, observer, Voided608Response.newBuilder().setMonth(request.getMonth()).setRecords(2)
                .addRanges(VoidedRange608.newBuilder().setSeries("B02").setFrom(1).setTo(2).setDgiiType("10"))
                .addRanges(VoidedRange608.newBuilder().setSeries("B02").setFrom(3).setTo(9)).build());
        }

        @Override
        public void exportVoided608(SalesTaxReportRequest request, StreamObserver<SalesTaxReportFileResponse> observer) {
            reply(request, observer, SalesTaxReportFileResponse.newBuilder()
                .setFileName("DGII_F_608_401007551_202611.TXT").setContent("608|401007551|202611|1\r\nfila").setRecords(1)
                .build());
        }

        private <T> void reply(SalesTaxReportRequest request, StreamObserver<T> observer, T response) {
            requests.add(request);
            var status = fails.get();
            if (status != null) {
                observer.onError(status.asRuntimeException());
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }
    }
}
