package com.sanigest.gateway.controllers.payable;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.purchasing.PayableServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Accounts payable and payments against a simulated gRPC Purchasing Service: filters, form of the payment and errors. */
class PayableGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final String PURCHASE = "00000000-0000-4000-c000-000100000010";
    private static final String SUPPLIER = "00000000-0000-4000-b000-000000000001";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final List<ListPayablesRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterSupplierPaymentRequest> registered = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<ImportOpeningPayablesRequest> imported = new AtomicReference<>();
    private final AtomicReference<DeleteOpeningPayableRequest> deleted = new AtomicReference<>();
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new PayableGatewayController(new PayableServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static Map<String, Object> paymentBody() {
        var body = new HashMap<String, Object>();
        body.put("amount", "500.00");
        body.put("paymentDate", "2027-01-10");
        body.put("method", "CHECK");
        body.put("account", "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
        body.put("reference", "CHK-1");
        body.put("purchaseVersion", 3);
        return body;
    }

    private WebTestClient.ResponseSpec pay(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/purchases/" + PURCHASE + "/payments")
            .header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec importOpenings(Object body) {
        return webClient.post().uri("/companies/10/payables/opening-balances/import").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void importsOpeningBalances() {
        var rows = List.of(Map.of("supplierTaxId", "131000001", "number", "A-1", "documentDate", "2026-11-10", "dueDate", "2026-12-10",
            "balance", "1180.00", "itbis", "180.00", "type", "EXPENSE"), Map.of("supplierName", "Ana"));
        importOpenings(Map.of("rows", rows, "validateOnly", true)).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("File checked")
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows[0]").isEqualTo(1);
        var request = imported.get();
        assertTrue(request.getValidateOnly());
        assertEquals(10, request.getCompanyId());
        assertEquals(OpeningPayable.newBuilder().setSupplierTaxId("131000001").setNumber("A-1").setDocumentDate("2026-11-10")
            .setDueDate("2026-12-10").setBalance("1180.00").setItbis("180.00").setType(PurchaseType.PURCHASE_TYPE_EXPENSE).build(), request.getRows(0));
        assertEquals("Ana", request.getRows(1).getSupplierName());

        importOpenings(Map.of("rows", rows)).expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Import completed");
        failWith.set(Status.INVALID_ARGUMENT.withDescription("rows[1].number: required"));
        importOpenings(Map.of("rows", rows)).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("rows[1].number: Required");
        importOpenings(Map.of("rows", List.of(Map.of("paid", "1")))).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("rows[0].paid: Field not allowed");
        importOpenings(Map.of("rows", List.of())).expectStatus().isBadRequest();
        webClient.post().uri("/companies/10/payables/opening-balances/import").exchange().expectStatus()
            .isUnauthorized();
    }

    @Test
    void deletesAnOpeningBalance() {
        String uri = "/companies/10/payables/opening-balances/" + PURCHASE;
        webClient.delete().uri(uri).exchange().expectStatus().isUnauthorized();
        assertNull(deleted.get());
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Opening balance deleted");
        assertEquals(PURCHASE, deleted.get().getPurchaseId());
        failWith.set(Status.ALREADY_EXISTS.withDescription("ya tiene pagos"));
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isEqualTo(409);
        failWith.set(Status.NOT_FOUND);
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isNotFound();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/payables").exchange().expectStatus().isUnauthorized();
        pay(paymentBody(), KEY);
        assertTrue(listed.isEmpty());
    }

    @Test
    void listsTranslatingFiltersAndSummary() {
        webClient.get().uri("/companies/10/payables?status=OVERDUE&aging=D1_30&type=EXPENSE&supplierId=" + SUPPLIER
                + "&includePaid=true&sort=-balance&page=1&size=5&search=luz&from=2027-01-01&to=2027-01-31")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Payables retrieved")
            .jsonPath("$.data.items[0].type").isEqualTo("EXPENSE")
            .jsonPath("$.data.items[0].paymentStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.items[0].supplierInvoiceNumber").isEqualTo("F-77")
            .jsonPath("$.data.items[0].ncf").doesNotExist()
            .jsonPath("$.data.items[0].daysOverdue").isEqualTo(6)
            .jsonPath("$.data.summary.d1_30").isEqualTo("1624.00")
            .jsonPath("$.data.summary.paidInRange").isEqualTo("1000.00")
            .jsonPath("$.data.totalElements").isEqualTo(1);

        var request = listed.getFirst();
        assertEquals(PayableStatusFilter.PAYABLE_STATUS_FILTER_OVERDUE, request.getStatus());
        assertEquals(PayableAging.PAYABLE_AGING_D1_30, request.getAging());
        assertEquals(PurchaseType.PURCHASE_TYPE_EXPENSE, request.getType());
        assertEquals(PayableSort.PAYABLE_SORT_BALANCE_DESC, request.getSort());
        assertEquals(SUPPLIER, request.getSupplierId());
        assertTrue(request.getIncludePaid());
        assertEquals("luz", request.getQuery());
        assertEquals(1, request.getPage());
    }

    @Test
    void agingBySupplierDoesNotCollideWithTheDetail() {
        webClient.get().uri("/companies/10/payables/by-supplier?page=1&size=5").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Aging retrieved")
            .jsonPath("$.data.items[0].supplierName").isEqualTo("Duarte")
            .jsonPath("$.data.items[0].d31_60").isEqualTo("30.00")
            .jsonPath("$.data.summary.outstanding").isEqualTo("150.00")
            .jsonPath("$.data.summary.d90Plus").isEqualTo("50.00")
            .jsonPath("$.data.page").isEqualTo(1)
            .jsonPath("$.data.size").isEqualTo(5)
            .jsonPath("$.data.asOf").isEqualTo("2027-01-25");

        webClient.get().uri("/companies/10/payables/by-supplier?size=101").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        webClient.get().uri("/companies/10/payables/by-supplier").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void rejectsUnknownFilterValues() {
        webClient.get().uri("/companies/10/payables?status=overdue&type=SERVICE&sort=balance&supplierId=x")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(listed.isEmpty());
    }

    @Test
    void readsTheDetailWithVersionAndPayments() {
        webClient.get().uri("/companies/10/payables/" + PURCHASE).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.purchaseVersion").isEqualTo(4)
            .jsonPath("$.data.payments[0].number").isEqualTo("PAG-000001")
            .jsonPath("$.data.payments[0].reference").doesNotExist();
    }

    @Test
    void thePaymentNeedsAnAccount() {
        var body = paymentBody();
        body.remove("account");
        pay(body, KEY).expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("account: Required");
        body.put("account", "GENERAL_CASH");
        pay(body, KEY).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("account: Must be a valid UUID");
        assertTrue(registered.isEmpty());
    }

    @Test
    void registersAPaymentForwardingKeyAndVersion() {
        pay(paymentBody(), KEY)
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Payment recorded")
            .jsonPath("$.data.payment.number").isEqualTo("PAG-000002")
            .jsonPath("$.data.payment.method").isEqualTo("CHECK")
            .jsonPath("$.data.payment.notes").doesNotExist()
            .jsonPath("$.data.paymentStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.purchaseVersion").isEqualTo(4);

        var request = registered.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b", request.getAccountId());
        assertEquals(3, request.getPurchaseVersion());
        assertEquals(SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_CHECK, request.getMethod());
    }

    @Test
    void thePaymentNeedsAKeyKnownFieldsAndAVersion() {
        pay(paymentBody(), null).expectStatus().isBadRequest();
        pay(paymentBody(), "no-uuid").expectStatus().isBadRequest();
        var extra = paymentBody();
        extra.put("invoiceVersion", 3);
        pay(extra, KEY).expectStatus().isBadRequest();
        var noVersion = paymentBody();
        noVersion.remove("purchaseVersion");
        pay(noVersion, KEY).expectStatus().isBadRequest();
        var badMethod = paymentBody();
        badMethod.put("method", "BITCOIN");
        pay(badMethod, KEY).expectStatus().isBadRequest();
        assertTrue(registered.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.ALREADY_EXISTS.withDescription("The purchase is already paid"));
        pay(paymentBody(), KEY).expectStatus().isEqualTo(409);
        failWith.set(Status.INVALID_ARGUMENT.withDescription("amount: overBalanceDue"));
        pay(paymentBody(), KEY).expectStatus().isBadRequest();
        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permiso"));
        pay(paymentBody(), KEY).expectStatus().isForbidden();
        failWith.set(Status.NOT_FOUND.withDescription("The payable does not exist in the company"));
        webClient.get().uri("/companies/10/payables/" + PURCHASE).header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();
    }

    @Test
    void theWithholdingTravelsWithThePayment() {
        var body = paymentBody();
        body.put("withholding", Map.of("isrConcept", "ISR_FEES", "isrBase", "300.00", "itbisConcept", "ITBIS_INDIVIDUAL",
            "itbisBase", "54.00"));
        pay(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.payment.isrWithheld").isEqualTo("45.00")
            .jsonPath("$.data.payment.itbisWithheld").isEqualTo("0.00")
            .jsonPath("$.data.payment.net").isEqualTo("455.00")
            .jsonPath("$.data.payment.withholding.isr.concept").isEqualTo("ISR_FEES")
            .jsonPath("$.data.payment.withholding.isr.rate").isEqualTo("15.00")
            .jsonPath("$.data.payment.withholding.itbis").doesNotExist()
            .jsonPath("$.data.isrWithheld").isEqualTo("45.00")
            .jsonPath("$.data.withholdable.isrConcept").isEqualTo("ISR_FEES")
            .jsonPath("$.data.withholdable.supplierTaxId").doesNotExist();
        var sent = registered.getFirst().getWithholding();
        assertEquals(WithholdingConcept.WITHHOLDING_CONCEPT_ISR_FEES, sent.getIsrConcept());
        assertEquals("300.00", sent.getIsrBase());
        assertEquals(WithholdingConcept.WITHHOLDING_CONCEPT_ITBIS_INDIVIDUAL, sent.getItbisConcept());
        assertEquals("54.00", sent.getItbisBase());

        // A concept of another tax, an extra field or something that is not an object do not reach the service
        body.put("withholding", Map.of("isrConcept", "ITBIS_SECURITY"));
        pay(body, KEY).expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo(
            "withholding.isrConcept: Value not allowed. Values: ISR_RENT, ISR_FEES, ISR_OTHER, ISR_TECHNICAL");
        body.put("withholding", Map.of("isrAmount", "45.00"));
        pay(body, KEY).expectStatus().isBadRequest();
        body.put("withholding", "45.00");
        pay(body, KEY).expectStatus().isBadRequest();
        assertEquals(1, registered.size());
    }

    @Test
    void listsTheWithholdingRates() {
        webClient.get().uri("/companies/10/withholding-rates").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].concept").isEqualTo("ISR_FEES")
            .jsonPath("$.data[0].validFrom").isEqualTo("2026-07-01")
            .jsonPath("$.data[0].rate").isEqualTo("15.00");
        webClient.get().uri("/companies/10/withholding-rates").exchange().expectStatus().isUnauthorized();
    }

    private static PayableSummary summary() {
        return PayableSummary.newBuilder().setPurchaseId(PURCHASE).setPurchaseNumber("CMP-000010")
            .setType(PurchaseType.PURCHASE_TYPE_EXPENSE).setConcept("Factura de luz").setSupplierId(SUPPLIER)
            .setSupplierName("Edesur").setSupplierInvoiceNumber("F-77").setDocumentDate("2026-12-20")
            .setDueDate("2027-01-19").setTotal("2624.00").setPaid("1000.00").setBalance("1624.00")
            .setPaymentStatus(PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_PARTIAL).setDaysOverdue(6).build();
    }

    private static SupplierPayment.Builder payment(String number) {
        return SupplierPayment.newBuilder().setCreatedAt(AT).setId(KEY).setNumber(number).setAmount("1000.00")
            .setPaymentDate("2027-01-05").setMethod(SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_CASH)
            .setCreatedBy("Carla Contable");
    }

    private final class Backend extends PayableServiceGrpc.PayableServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void importOpeningPayables(ImportOpeningPayablesRequest request,
                StreamObserver<ImportOpeningPayablesResponse> observer) {
            imported.set(request);
            if (failed(observer)) return;
            observer.onNext(ImportOpeningPayablesResponse.newBuilder().setNewCount(1).addExistingRows(1).build());
            observer.onCompleted();
        }

        @Override
        public void deleteOpeningPayable(DeleteOpeningPayableRequest request,
                StreamObserver<DeleteOpeningPayableResponse> observer) {
            deleted.set(request);
            if (failed(observer)) return;
            observer.onNext(DeleteOpeningPayableResponse.getDefaultInstance());
            observer.onCompleted();
        }

        @Override
        public void listPayables(ListPayablesRequest request, StreamObserver<ListPayablesResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListPayablesResponse.newBuilder().addPayables(summary())
                .setPage(PageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(1).setTotalPages(1))
                .setSummary(PayableTotals.newBuilder().setOutstanding("1624.00").setOverdue("1624.00")
                    .setCurrent("0.00").setD130("1624.00").setD3160("0.00").setD6190("0.00").setD90Plus("0.00")
                    .setPaidInRange("1000.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void listPayablesBySupplier(ListPayablesBySupplierRequest request,
                StreamObserver<ListPayablesBySupplierResponse> observer) {
            var amounts = AgingAmounts.newBuilder().setOutstanding("150.00").setOverdue("140.00").setCurrent("10.00")
                .setD130("20.00").setD3160("30.00").setD6190("40.00").setD90Plus("50.00");
            observer.onNext(ListPayablesBySupplierResponse.newBuilder()
                .addSuppliers(SupplierAgingRow.newBuilder().setSupplierId(KEY).setSupplierName("Duarte").setAmounts(amounts))
                .setPage(PageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(6).setTotalPages(2))
                .setSummary(amounts).setAsOf("2027-01-25").build());
            observer.onCompleted();
        }

        @Override
        public void getPayable(GetPayableRequest request, StreamObserver<PayableResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(PayableResponse.newBuilder().setPayable(summary()).setPurchaseVersion(4)
                .addPayments(payment("PAG-000001")).build());
            observer.onCompleted();
        }

        @Override
        public void listWithholdingRates(ListWithholdingRatesRequest request,
                StreamObserver<ListWithholdingRatesResponse> observer) {
            observer.onNext(ListWithholdingRatesResponse.newBuilder().addRates(WithholdingRate.newBuilder()
                .setConcept(WithholdingConcept.WITHHOLDING_CONCEPT_ISR_FEES).setValidFrom("2026-07-01").setRate("15.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void registerSupplierPayment(RegisterSupplierPaymentRequest request,
                StreamObserver<RegisterSupplierPaymentResponse> observer) {
            registered.add(request);
            if (failed(observer)) return;
            var payment = payment("PAG-000002").setAmount(request.getAmount()).setMethod(request.getMethod())
                .setReference(request.getReference());
            var response = RegisterSupplierPaymentResponse.newBuilder();
            if (request.hasWithholding()) {
                payment.setPaidOut("455.00").setWithholding(Withholding.newBuilder()
                    .setIsrConcept(request.getWithholding().getIsrConcept()).setIsrRate("15.00")
                    .setIsrBase(request.getWithholding().getIsrBase()).setIsrAmount("45.00"));
                response.setIsrWithheld("45.00").setWithholdable(Withholdable.newBuilder()
                    .setIsrConcept(request.getWithholding().getIsrConcept()));
            }
            observer.onNext(response.setPayment(payment)
                .setBalance("1124.00").setPaymentStatus(PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_PARTIAL)
                .setPurchaseVersion(request.getPurchaseVersion() + 1).build());
            observer.onCompleted();
        }
    }
}
