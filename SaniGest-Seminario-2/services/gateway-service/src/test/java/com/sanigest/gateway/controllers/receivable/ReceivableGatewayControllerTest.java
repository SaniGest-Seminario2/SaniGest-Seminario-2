package com.sanigest.gateway.controllers.receivable;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.ReceivableServiceClient;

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

/** Accounts receivable and collections against a simulated gRPC Billing Service: filters, form of the collection and errors. */
class ReceivableGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final String INVOICE = "00000000-0000-4000-c000-000100000011";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private final List<ListReceivablesRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterPaymentRequest> registered = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<ImportOpeningReceivablesRequest> imported = new AtomicReference<>();
    private final AtomicReference<UpdateReminderScheduleRequest> scheduled = new AtomicReference<>();
    private final AtomicReference<SendCollectionReminderRequest> reminded = new AtomicReference<>();
    private final AtomicReference<DeleteOpeningReceivableRequest> deleted = new AtomicReference<>();
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new ReceivableGatewayController(new ReceivableServiceClient(channel, Duration.ofSeconds(5))))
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
        body.put("method", "TRANSFER");
        body.put("account", "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
        body.put("reference", "TRX-1");
        body.put("invoiceVersion", 3);
        return body;
    }

    private WebTestClient.ResponseSpec pay(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/invoices/" + INVOICE + "/payments")
            .header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec importOpenings(Object body) {
        return webClient.post().uri("/companies/10/receivables/opening-balances/import").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void importsOpeningBalances() {
        var rows = List.of(Map.of("customerTaxId", "131000001", "number", "A-1", "issueDate", "2026-11-10", "dueDate", "2026-12-10",
            "balance", "1180.00", "itbis", "180.00"), Map.of("customerName", "Ana"));
        importOpenings(Map.of("rows", rows, "validateOnly", true)).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("File checked")
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows[0]").isEqualTo(1);
        var request = imported.get();
        assertTrue(request.getValidateOnly());
        assertEquals(10, request.getCompanyId());
        assertEquals(OpeningReceivable.newBuilder().setCustomerTaxId("131000001").setNumber("A-1").setIssueDate("2026-11-10")
            .setDueDate("2026-12-10").setBalance("1180.00").setItbis("180.00").build(), request.getRows(0));
        assertEquals("Ana", request.getRows(1).getCustomerName());

        importOpenings(Map.of("rows", rows)).expectStatus().isOk().expectBody().jsonPath("$.message").isEqualTo("Import completed");
        failWith.set(Status.INVALID_ARGUMENT.withDescription("rows[1].number: required"));
        importOpenings(Map.of("rows", rows)).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("rows[1].number: Required");
        importOpenings(Map.of("rows", List.of(Map.of("paid", "1")))).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("rows[0].paid: Field not allowed");
        importOpenings(Map.of("rows", List.of())).expectStatus().isBadRequest();
        webClient.post().uri("/companies/10/receivables/opening-balances/import").exchange().expectStatus()
            .isUnauthorized();
    }

    private WebTestClient.ResponseSpec remind(Object body) {
        return webClient.post().uri("/companies/10/receivables/" + INVOICE + "/reminders")
            .header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void sendsACollectionReminder() {
        remind(Map.of("includeOverdue", true)).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Reminder sent")
            .jsonPath("$.data.recipientEmail").isEqualTo("compras@duarte.example")
            .jsonPath("$.data.documents").isEqualTo(2)
            .jsonPath("$.data.total").isEqualTo("1624.00")
            .jsonPath("$.data.sentOn").isEqualTo("2027-01-25");
        assertEquals(SendCollectionReminderRequest.newBuilder().setCompanyId(10).setInvoiceId(INVOICE).setIncludeOverdue(true)
            .build(), reminded.get());
        remind(Map.of()).expectStatus().isOk();
        assertFalse(reminded.get().getIncludeOverdue());

        remind(Map.of("includeOverdue", "true")).expectStatus().isBadRequest();
        remind(Map.of("email", "otro@example.com")).expectStatus().isBadRequest();
        failWith.set(Status.INVALID_ARGUMENT.withDescription("customerId: El cliente no tiene correo"));
        remind(Map.of()).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("customerId: El cliente no tiene correo");
        webClient.post().uri("/companies/10/receivables/" + INVOICE + "/reminders").exchange().expectStatus()
            .isUnauthorized();
    }

    private WebTestClient.ResponseSpec schedule(Object body) {
        return webClient.put().uri("/companies/10/receivables/reminder-schedule").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void readsAndSavesTheAutomaticReminders() {
        webClient.get().uri("/companies/10/receivables/reminder-schedule").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody().jsonPath("$.data.days[0]").isEqualTo(-3).jsonPath("$.data.included").isEqualTo(true);
        schedule(Map.of("days", List.of(-3, 7))).expectStatus().isOk().expectBody().jsonPath("$.data.days[1]").isEqualTo(7);
        assertEquals(List.of(-3, 7), scheduled.get().getDaysList());
        schedule(Map.of("days", List.of())).expectStatus().isOk();
        assertEquals(0, scheduled.get().getDaysCount());

        for (var invalid : List.of(Map.of(), Map.of("days", 7), Map.of("days", List.of("7")), Map.of("days", List.of(1.5)),
                Map.of("days", Collections.nCopies(11, 0)))) {
            schedule(invalid).expectStatus().isBadRequest().expectBody()
                .jsonPath("$.data").isEqualTo("days: Must be a list of 10 whole numbers or fewer");
        }
        webClient.get().uri("/companies/10/receivables/reminder-schedule").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void theDetailShowsTheLastReminder() {
        webClient.get().uri("/companies/10/receivables/" + INVOICE).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("$.data.lastReminderOn").isEqualTo("2027-01-20");
    }

    @Test
    void deletesAnOpeningBalance() {
        String uri = "/companies/10/receivables/opening-balances/" + INVOICE;
        webClient.delete().uri(uri).exchange().expectStatus().isUnauthorized();
        assertNull(deleted.get());
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Opening balance deleted");
        assertEquals(INVOICE, deleted.get().getInvoiceId());
        failWith.set(Status.ALREADY_EXISTS.withDescription("ya tiene pagos"));
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isEqualTo(409);
        failWith.set(Status.NOT_FOUND);
        webClient.delete().uri(uri).header("Authorization", TOKEN).exchange().expectStatus().isNotFound();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/receivables").exchange().expectStatus().isUnauthorized();
        assertTrue(listed.isEmpty());
    }

    @Test
    void listsTranslatingFiltersAndSummary() {
        webClient.get().uri("/companies/10/receivables?status=OVERDUE&aging=D1_30&includePaid=true&sort=-balance&page=1"
                + "&size=5&search=duarte&from=2027-01-01&to=2027-01-31")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.items[0].paymentStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.items[0].daysOverdue").isEqualTo(6)
            .jsonPath("$.data.summary.d1_30").isEqualTo("1624.00")
            .jsonPath("$.data.summary.d90Plus").isEqualTo("0.00")
            .jsonPath("$.data.totalElements").isEqualTo(1);

        var request = listed.getFirst();
        assertEquals(ReceivableStatusFilter.RECEIVABLE_STATUS_FILTER_OVERDUE, request.getStatus());
        assertEquals(ReceivableAging.RECEIVABLE_AGING_D1_30, request.getAging());
        assertEquals(ReceivableSort.RECEIVABLE_SORT_BALANCE_DESC, request.getSort());
        assertTrue(request.getIncludePaid());
        assertEquals("duarte", request.getQuery());
        assertEquals(1, request.getPage());
    }

    @Test
    void customerBalancesTakeAListOfIdsAndDoNotCollideWithTheDetail() {
        webClient.get().uri("/companies/10/receivables/customer-balances?customerIds=" + INVOICE + "," + KEY)
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.length()").isEqualTo(2)
            .jsonPath("$.data[1].customerId").isEqualTo(KEY)
            .jsonPath("$.data[1].outstandingBalance").isEqualTo("5.00");

        for (String query : List.of("", "?customerIds=", "?customerIds=no-uuid")) {
            webClient.get().uri("/companies/10/receivables/customer-balances" + query)
                .header("Authorization", TOKEN).exchange().expectStatus().isBadRequest();
        }
        webClient.get().uri("/companies/10/receivables/customer-balances?customerIds=" + KEY).exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void agingByCustomerDoesNotCollideWithTheDetail() {
        webClient.get().uri("/companies/10/receivables/by-customer?page=1&size=5").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Aging retrieved")
            .jsonPath("$.data.items[0].customerName").isEqualTo("Duarte")
            .jsonPath("$.data.items[0].d31_60").isEqualTo("30.00")
            .jsonPath("$.data.summary.outstanding").isEqualTo("150.00")
            .jsonPath("$.data.summary.d90Plus").isEqualTo("50.00")
            .jsonPath("$.data.page").isEqualTo(1)
            .jsonPath("$.data.size").isEqualTo(5)
            .jsonPath("$.data.asOf").isEqualTo("2027-01-25");

        webClient.get().uri("/companies/10/receivables/by-customer?size=101").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        webClient.get().uri("/companies/10/receivables/by-customer").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void theCollectionsOfACustomerCarryTheirInvoiceAndDoNotCollideWithTheDetail() {
        webClient.get().uri("/companies/10/receivables/payments?customerId=" + KEY + "&page=1&size=5")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Collections retrieved")
            .jsonPath("$.data.items[0].invoiceId").isEqualTo(INVOICE)
            .jsonPath("$.data.items[0].invoiceNumber").isEqualTo("FAC-000001")
            .jsonPath("$.data.items[0].payment.number").isEqualTo("REC-" + KEY.substring(0, 6))
            .jsonPath("$.data.items[0].payment.method").isEqualTo("CASH")
            .jsonPath("$.data.page").isEqualTo(1)
            .jsonPath("$.data.size").isEqualTo(5)
            .jsonPath("$.data.totalElements").isEqualTo(6);

        for (String query : List.of("", "?customerId=", "?customerId=no-uuid", "?customerId=" + KEY + "&size=101")) {
            webClient.get().uri("/companies/10/receivables/payments" + query).header("Authorization", TOKEN).exchange()
                .expectStatus().isBadRequest();
        }
        webClient.get().uri("/companies/10/receivables/payments?customerId=" + KEY).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void rejectsUnknownFilterValues() {
        webClient.get().uri("/companies/10/receivables?status=overdue&sort=balance&includePaid=si")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(listed.isEmpty());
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
            .jsonPath("$.message").isEqualTo("Collection recorded")
            .jsonPath("$.data.payment.number").isEqualTo("REC-000001")
            .jsonPath("$.data.payment.method").isEqualTo("TRANSFER")
            .jsonPath("$.data.payment.notes").doesNotExist()
            .jsonPath("$.data.paymentStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.invoiceVersion").isEqualTo(4);

        var request = registered.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b", request.getAccountId());
        assertEquals(3, request.getInvoiceVersion());
        assertEquals(PaymentMethod.PAYMENT_METHOD_TRANSFER, request.getMethod());
    }

    @Test
    void aCollectionThatIsAllWithholdingHasNoMethodNorAccount() {
        var body = paymentBody();
        body.remove("method");
        body.remove("account");
        body.put("isrWithheld", "400.00");
        body.put("itbisWithheld", "100.00");
        pay(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.payment.method").doesNotExist()
            .jsonPath("$.data.payment.isrWithheld").isEqualTo("400.00")
            .jsonPath("$.data.payment.itbisWithheld").isEqualTo("100.00")
            .jsonPath("$.data.payment.withholding").doesNotExist();
        var request = registered.getFirst();
        assertEquals(PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, request.getMethod());
        assertEquals("", request.getAccountId());
        assertEquals("400.00", request.getIsrWithheld());
        assertEquals("100.00", request.getItbisWithheld());
    }

    @Test
    void thePaymentNeedsAKeyKnownFieldsAndAVersion() {
        pay(paymentBody(), null).expectStatus().isBadRequest();
        var extra = paymentBody();
        extra.put("createdBy", "x");
        pay(extra, KEY).expectStatus().isBadRequest();
        var noVersion = paymentBody();
        noVersion.remove("invoiceVersion");
        pay(noVersion, KEY).expectStatus().isBadRequest();
        var badMethod = paymentBody();
        badMethod.put("method", "BITCOIN");
        pay(badMethod, KEY).expectStatus().isBadRequest();
        assertTrue(registered.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.ALREADY_EXISTS.withDescription("The invoice is already paid"));
        pay(paymentBody(), KEY).expectStatus().isEqualTo(409);
        failWith.set(Status.INVALID_ARGUMENT.withDescription("amount: overBalanceDue"));
        pay(paymentBody(), KEY).expectStatus().isBadRequest();
        failWith.set(Status.NOT_FOUND.withDescription("The receivable does not exist in the company"));
        webClient.get().uri("/companies/10/receivables/" + INVOICE).header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();
    }

    private static ReceivableSummary summary() {
        return ReceivableSummary.newBuilder().setInvoiceId(INVOICE).setInvoiceNumber("FAC-000001")
            .setNcf("B0100000001").setCustomerName("Comercial Duarte SRL").setIssueDate("2026-12-20")
            .setDueDate("2027-01-19").setTotal("2624.00").setCollected("1000.00").setBalance("1624.00")
            .setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PARTIAL).setDaysOverdue(6).build();
    }

    private final class Backend extends ReceivableServiceGrpc.ReceivableServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void getCustomerBalances(GetCustomerBalancesRequest request,
                StreamObserver<CustomerBalancesResponse> observer) {
            var response = CustomerBalancesResponse.newBuilder();
            request.getCustomerIdsList().forEach(id -> response.addBalances(
                CustomerBalance.newBuilder().setCustomerId(id).setOutstanding("5.00")));
            observer.onNext(response.build());
            observer.onCompleted();
        }

        @Override
        public void importOpeningReceivables(ImportOpeningReceivablesRequest request,
                StreamObserver<ImportOpeningReceivablesResponse> observer) {
            imported.set(request);
            if (failed(observer)) return;
            observer.onNext(ImportOpeningReceivablesResponse.newBuilder().setNewCount(1).addExistingRows(1).build());
            observer.onCompleted();
        }

        @Override
        public void getReminderSchedule(GetReminderScheduleRequest request, StreamObserver<ReminderScheduleResponse> observer) {
            observer.onNext(ReminderScheduleResponse.newBuilder().addDays(-3).setIncluded(true).build());
            observer.onCompleted();
        }

        @Override
        public void updateReminderSchedule(UpdateReminderScheduleRequest request,
                StreamObserver<ReminderScheduleResponse> observer) {
            scheduled.set(request);
            observer.onNext(ReminderScheduleResponse.newBuilder().addAllDays(request.getDaysList()).setIncluded(true).build());
            observer.onCompleted();
        }

        @Override
        public void sendCollectionReminder(SendCollectionReminderRequest request,
                StreamObserver<SendCollectionReminderResponse> observer) {
            reminded.set(request);
            if (failed(observer)) return;
            observer.onNext(SendCollectionReminderResponse.newBuilder().setRecipientEmail("compras@duarte.example")
                .setDocuments(2).setTotal("1624.00").setSentOn("2027-01-25").build());
            observer.onCompleted();
        }

        @Override
        public void deleteOpeningReceivable(DeleteOpeningReceivableRequest request,
                StreamObserver<DeleteOpeningReceivableResponse> observer) {
            deleted.set(request);
            if (failed(observer)) return;
            observer.onNext(DeleteOpeningReceivableResponse.getDefaultInstance());
            observer.onCompleted();
        }

        @Override
        public void listReceivables(ListReceivablesRequest request,
                StreamObserver<ListReceivablesResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListReceivablesResponse.newBuilder().addReceivables(summary())
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(1).setTotalPages(1))
                .setSummary(ReceivableTotals.newBuilder().setOutstanding("1624.00").setOverdue("1624.00")
                    .setCurrent("0.00").setD130("1624.00").setD3160("0.00").setD6190("0.00").setD90Plus("0.00")
                    .setCollectedInRange("1000.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void listReceivablesByCustomer(ListReceivablesByCustomerRequest request,
                StreamObserver<ListReceivablesByCustomerResponse> observer) {
            var amounts = AgingAmounts.newBuilder().setOutstanding("150.00").setOverdue("140.00").setCurrent("10.00")
                .setD130("20.00").setD3160("30.00").setD6190("40.00").setD90Plus("50.00");
            observer.onNext(ListReceivablesByCustomerResponse.newBuilder()
                .addCustomers(CustomerAgingRow.newBuilder().setCustomerId(KEY).setCustomerName("Duarte").setAmounts(amounts))
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(6).setTotalPages(2))
                .setSummary(amounts).setAsOf("2027-01-25").build());
            observer.onCompleted();
        }

        @Override
        public void listCustomerPayments(ListCustomerPaymentsRequest request,
                StreamObserver<ListCustomerPaymentsResponse> observer) {
            observer.onNext(ListCustomerPaymentsResponse.newBuilder()
                .addPayments(CustomerPayment.newBuilder().setInvoiceId(INVOICE).setInvoiceNumber("FAC-000001")
                    .setPayment(Payment.newBuilder().setId(KEY).setNumber("REC-" + request.getCustomerId().substring(0, 6))
                        .setAmount("500.00").setPaymentDate("2027-01-10").setMethod(PaymentMethod.PAYMENT_METHOD_CASH)
                        .setCreatedBy("Ana").setCreatedAt(AT).setIsrWithheld("0.00").setItbisWithheld("0.00").setReceived("500.00")))
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(6).setTotalPages(2)).build());
            observer.onCompleted();
        }

        @Override
        public void getReceivable(GetReceivableRequest request, StreamObserver<ReceivableResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(ReceivableResponse.newBuilder().setReceivable(summary()).setInvoiceVersion(4)
                .setLastReminderOn("2027-01-20").build());
            observer.onCompleted();
        }

        @Override
        public void registerPayment(RegisterPaymentRequest request,
                StreamObserver<RegisterPaymentResponse> observer) {
            registered.add(request);
            if (failed(observer)) return;
            observer.onNext(RegisterPaymentResponse.newBuilder()
                .setPayment(Payment.newBuilder().setCreatedAt(AT).setId(KEY).setNumber("REC-000001").setAmount(request.getAmount())
                    .setPaymentDate(request.getPaymentDate()).setMethod(request.getMethod())
                    .setReference(request.getReference()).setCreatedBy("Ana Cajera")
                    .setIsrWithheld(request.getIsrWithheld()).setItbisWithheld(request.getItbisWithheld()))
                .setBalance("2124.00").setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PARTIAL)
                .setInvoiceVersion(request.getInvoiceVersion() + 1).build());
            observer.onCompleted();
        }
    }
}
