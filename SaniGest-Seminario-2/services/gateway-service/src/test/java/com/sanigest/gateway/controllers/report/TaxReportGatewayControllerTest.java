package com.sanigest.gateway.controllers.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.purchasing.v1.Excluded606;
import com.sanigest.contract.purchasing.v1.Excluded606Reason;
import com.sanigest.contract.purchasing.v1.Problem606;
import com.sanigest.contract.purchasing.v1.PurchaseTaxReportServiceGrpc;
import com.sanigest.contract.purchasing.v1.PurchaseTaxes;
import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.Row606;
import com.sanigest.contract.purchasing.v1.Row606Kind;
import com.sanigest.contract.purchasing.v1.WithheldTotal;
import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.purchasing.PurchaseTaxReportServiceClient;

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

/** The 606 against a simulated gRPC Purchasing: form, translation and errors. */
class TaxReportGatewayControllerTest {

    private final List<Purchases606Request> requests = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> fails = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Reports()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new TaxReportGatewayController(
                new PurchaseTaxReportServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/companies/10/reports/606" + path).header("Authorization", "Bearer t").exchange();
    }

    @Test
    void theReportIsTranslatedAndMissingDataIsNull() {
        get("?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Form 606 retrieved")
            .jsonPath("$.data.taxId").isEqualTo("401007551")
            .jsonPath("$.data.rows[0].kind").isEqualTo("WITHHOLDING")
            .jsonPath("$.data.rows[0].taxId").isEmpty()
            .jsonPath("$.data.rows[0].modifiedNcf").isEmpty()
            .jsonPath("$.data.rows[0].paidOn").isEqualTo("2026-11-20")
            .jsonPath("$.data.rows[0].isrType").isEqualTo("02")
            .jsonPath("$.data.rows[0].problems[0]").isEqualTo("TAX_ID")
            .jsonPath("$.data.rows[0].taxes.legalTip").isEqualTo("100.00")
            .jsonPath("$.data.totals.isrWithheld").isEqualTo("150.00")
            .jsonPath("$.data.excluded[0].reason").isEqualTo("CONSUMER")
            .jsonPath("$.data.drafts").isEqualTo(2)
            .jsonPath("$.data.withheld[0].concept").isEqualTo("ISR_FEES");
        assertEquals(10, requests.getFirst().getCompanyId());
        assertEquals("2026-11", requests.getFirst().getMonth());
    }

    @Test
    void theFileTravelsInTheBody() {
        get("/file?month=2026-11").expectStatus().isOk().expectBody()
            .jsonPath("$.data.fileName").isEqualTo("DGII_F_606_401007551_202611.TXT")
            .jsonPath("$.data.content").isEqualTo("606|401007551|202611|1\r\nfila")
            .jsonPath("$.data.records").isEqualTo(1);
    }

    @Test
    void theMonthAndTheTokenAreRequired() {
        get("").expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("month: Required");
        webClient.get().uri("/companies/10/reports/606/file?month=2026-11").exchange().expectStatus().isUnauthorized();
        assertTrue(requests.isEmpty());
    }

    @Test
    void theErrorsOfTheServiceArePropagated() {
        fails.set(Status.INVALID_ARGUMENT.withDescription("month: futureMonth"));
        get("?month=2030-01").expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("month: Can’t be a future month");
        fails.set(Status.PERMISSION_DENIED.withDescription("x"));
        get("/file?month=2026-11").expectStatus().isForbidden();
    }

    private final class Reports extends PurchaseTaxReportServiceGrpc.PurchaseTaxReportServiceImplBase {

        @Override
        public void getPurchases606(Purchases606Request request, StreamObserver<Purchases606Response> observer) {
            reply(request, observer, Purchases606Response.newBuilder().setMonth(request.getMonth()).setTaxId("401007551")
                .addRows(Row606.newBuilder().setKind(Row606Kind.ROW_606_KIND_WITHHOLDING).setNumber("CMP-000001")
                    .setPaidOn("2026-11-20").setIsrType("02").setIsrWithheld("150.00")
                    .setTaxes(PurchaseTaxes.newBuilder().setLegalTip("100.00"))
                    .addProblems(Problem606.PROBLEM_606_TAX_ID))
                .setIsrWithheld("150.00").setDrafts(2)
                .addExcluded(Excluded606.newBuilder().setReason(Excluded606Reason.EXCLUDED_606_REASON_CONSUMER))
                .addWithheld(WithheldTotal.newBuilder().setConcept(WithholdingConcept.WITHHOLDING_CONCEPT_ISR_FEES))
                .build());
        }

        @Override
        public void exportPurchases606(Purchases606Request request, StreamObserver<Purchases606FileResponse> observer) {
            reply(request, observer, Purchases606FileResponse.newBuilder()
                .setFileName("DGII_F_606_401007551_202611.TXT").setContent("606|401007551|202611|1\r\nfila").setRecords(1)
                .build());
        }

        private <T> void reply(Purchases606Request request, StreamObserver<T> observer, T response) {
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
