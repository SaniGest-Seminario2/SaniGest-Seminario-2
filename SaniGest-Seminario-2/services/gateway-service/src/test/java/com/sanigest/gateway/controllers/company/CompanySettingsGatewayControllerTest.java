package com.sanigest.gateway.controllers.company;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * GET/PUT {@code /companies/{companyId}/settings} against a simulated gRPC Company Service: form of the nested body,
 * forwarding of the Authorization header, mapping of the response (money as text) and of the errors.
 */
class CompanySettingsGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String USER = "16e6b328-d953-4ebc-a277-c301a0ac182d";

    private final List<Message> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(new Backend(), capture)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new CompanySettingsGatewayController(
                new CompanyServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    static Map<String, Object> validBody() {
        var body = new LinkedHashMap<String, Object>();
        body.put("version", 3);
        body.put("general", Map.of("language", "es-DO", "timezone", "America/Santo_Domingo", "fiscalYearStartMonth", 1,
            "quantityDecimals", 2));
        body.put("fiscal", Map.of("itbisRate", "18.00", "invoicingMode", "UNSET", "enabledReceiptTypes", List.of("B01", "B02")));
        body.put("finance", Map.of("defaultCreditTermDays", 30));
        body.put("inventory", Map.of("lowStockAlert", true, "allowNegativeStock", true, "expiryAlertDays", List.of(60, 10)));
        body.put("documents", Map.of("invoiceDisplayName", "", "invoiceFooter", "Gracias por su compra.",
            "quotePrefix", "COT-", "receiptPrefix", "REC-", "showContact", true,
            "emailInvoiceOnIssue", true));
        return body;
    }

    private WebTestClient.ResponseSpec put(Object body) {
        return webClient.put().uri("/companies/10/settings").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void getReturnsTheSettings() {
        webClient.get().uri("/companies/10/settings").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Settings retrieved")
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.version").isEqualTo(3)
            .jsonPath("$.data.general.quantityDecimals").isEqualTo(2)
            .jsonPath("$.data.fiscal.itbisRate").isEqualTo("18.00")
            .jsonPath("$.data.fiscal.enabledReceiptTypes[1]").isEqualTo("B02")
            .jsonPath("$.data.finance.defaultCreditTermDays").isEqualTo(30)
            .jsonPath("$.data.inventory.expiryAlertDays").isEqualTo(List.of(30, 15, 7))
            .jsonPath("$.data.documents.quotePrefix").isEqualTo("COT-")
            .jsonPath("$.data.updatedBy").isEqualTo(USER)
            .jsonPath("$.data.updatedAt").isEqualTo("2026-12-16T12:00:00Z");
        assertEquals(TOKEN, receivedAuthorization.get(0));
        assertEquals(10, ((GetCompanySettingsRequest) received.get(0)).getCompanyId());
    }

    @Test
    void putForwardsEverySectionToCompanyService() {
        put(validBody()).expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Settings updated");
        var request = (UpdateCompanySettingsRequest) received.get(0);
        assertEquals(10, request.getCompanyId());
        assertEquals(3, request.getVersion());
        assertEquals(1, request.getGeneral().getFiscalYearStartMonth());
        assertEquals(List.of("B01", "B02"), request.getFiscal().getEnabledReceiptTypesList());
        assertEquals(30, request.getFinance().getDefaultCreditTermDays());
        assertTrue(request.getInventory().getLowStockAlert());
        assertTrue(request.getInventory().getAllowNegativeStock());
        assertEquals(List.of(60, 10), request.getInventory().getExpiryAlertDaysList());
        assertTrue(request.getDocuments().getShowContact());
        assertEquals("REC-", request.getDocuments().getReceiptPrefix());
    }

    @Test
    void withoutAuthorizationIs401BeforeReadingTheBody() {
        webClient.get().uri("/companies/10/settings").exchange().expectStatus().isUnauthorized();
        webClient.put().uri("/companies/10/settings").contentType(MediaType.APPLICATION_JSON).bodyValue("{")
            .exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void shapeProblemsUseNestedPathsAndNeverReachTheService() {
        var body = validBody();
        body.remove("inventory");
        body.put("extra", 1);
        body.put("finance", Map.of("defaultCreditTermDays", "30", "openingCash", "1500.50"));
        body.put("fiscal", Map.of("itbisRate", 18, "invoicingMode", "UNSET", "enabledReceiptTypes", List.of()));
        body.put("general", Map.of("language", "es-DO"));
        body.put("version", "3");

        put(body).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.message").isEqualTo("Validation error")
            .jsonPath("$.data").value(detail -> {
                String text = (String) detail;
                for (String expected : List.of("extra: Field not allowed", "version: Must be a whole number",
                        "general.timezone: Required", "general.fiscalYearStartMonth: Required",
                        "finance.openingCash: Field not allowed", "fiscal.itbisRate: Must be text", "finance.defaultCreditTermDays: Must be a whole number",
                        "inventory: Required")) {
                    assertTrue(text.contains(expected), () -> "Missing «" + expected + "» in: " + text);
                }
            });
        webClient.get().uri("/companies/0/settings").header("Authorization", TOKEN).exchange().expectStatus()
            .isBadRequest();
        webClient.put().uri("/companies/10/settings").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue("[]").exchange().expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    @Test
    void theAlertDaysAreAListOfWholeNumbers() {
        for (Object days : new Object[] {"30", List.of("30"), List.of(7.5)}) {
            var body = validBody();
            body.put("inventory", Map.of("lowStockAlert", true, "expiryAlertDays", days));
            put(body).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
                .value(detail -> assertTrue(((String) detail).startsWith("inventory.expiryAlertDays: "), detail::toString));
        }
        assertTrue(received.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"ALREADY_EXISTS, 409", "PERMISSION_DENIED, 403", "INVALID_ARGUMENT, 400", "DEADLINE_EXCEEDED, 504"})
    void serviceErrorsAreMappedToHttp(Status.Code code, int http) {
        failWith.set(Status.fromCode(code).withDescription("finance.defaultCreditTermDays: wholeNumberBetween(min=1|max=365)"));
        put(validBody()).expectStatus().isEqualTo(http).expectBody().jsonPath("$.success").isEqualTo(false);
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {

        private void reply(Message request, StreamObserver<CompanySettingsResponse> observer, long companyId) {
            received.add(request);
            var failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            observer.onNext(CompanySettingsResponse.newBuilder().setCompanyId(companyId).setVersion(3)
                .setGeneral(GeneralSettings.newBuilder().setLanguage("es-DO").setTimezone("America/Santo_Domingo")
                    .setFiscalYearStartMonth(1).setQuantityDecimals(2))
                .setFiscal(FiscalSettings.newBuilder().setItbisRate("18.00").setInvoicingMode("UNSET")
                    .addEnabledReceiptTypes("B01").addEnabledReceiptTypes("B02"))
                .setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(30))
                .setInventory(InventorySettings.newBuilder().setLowStockAlert(true)
                    .addAllExpiryAlertDays(List.of(30, 15, 7)))
                .setDocuments(DocumentSettings.newBuilder().setQuotePrefix("COT-").setReceiptPrefix("REC-"))
                .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_797_422_400L))
                .setUpdatedBy(USER)
                .build());
            observer.onCompleted();
        }

        @Override
        public void getCompanySettings(GetCompanySettingsRequest request,
            StreamObserver<CompanySettingsResponse> other) {
            reply(request, other, request.getCompanyId());
        }

        @Override
        public void updateCompanySettings(UpdateCompanySettingsRequest request,
            StreamObserver<CompanySettingsResponse> other) {
            reply(request, other, request.getCompanyId());
        }
    }
}
