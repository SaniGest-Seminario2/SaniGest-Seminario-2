package com.sanigest.gateway.controllers.invoice;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.contract.billing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.InvoiceServiceClient;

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

/**
 * {@code /companies/{companyId}/invoices} against a simulated gRPC Billing Service: form of the request,
 * Idempotency-Key header, {@code ncf} not accepted, forwarding of the Authorization header and mapping of the response
 * and of the errors.
 */
class InvoiceGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String ID = "00000000-0000-4000-c000-000100000011";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";
    private static final String CUSTOMER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String PRODUCT = "7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d";

    private final List<CreateInvoiceRequest> created = Collections.synchronizedList(new ArrayList<>());
    private final List<UpdateInvoiceRequest> updated = Collections.synchronizedList(new ArrayList<>());
    private final List<ListInvoicesRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<CreateCreditNoteRequest> credited = Collections.synchronizedList(new ArrayList<>());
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
        server = new GrpcServer(0, InsecureServerCredentials.create(),
            ServerInterceptors.intercept(new Backend(), capture)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new InvoiceGatewayController(new InvoiceServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static Map<String, Object> line() {
        var line = new HashMap<String, Object>();
        line.put("productId", PRODUCT);
        line.put("quantity", "2");
        line.put("unitPrice", "100.00");
        line.put("discountPercent", "10");
        line.put("itbisRate", "0.00");
        line.put("itbisExempt", true);
        line.put("manualPrice", true);
        return line;
    }

    private static Map<String, Object> invoiceBody() {
        var body = new HashMap<String, Object>();
        body.put("customerId", CUSTOMER);
        body.put("receiptType", "CREDITO_FISCAL");
        body.put("paymentCondition", "CREDIT");
        body.put("issueDate", "2026-12-20");
        body.put("dueDate", "2027-01-19");
        body.put("status", "ISSUED");
        body.put("lines", List.of(line()));
        return body;
    }

    private WebTestClient.ResponseSpec post(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/invoices").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/invoices").exchange().expectStatus().isUnauthorized();
        assertTrue(listed.isEmpty());
    }

    @Test
    void createsForwardingTheBodyTheKeyAndTheAuthorization() {
        post(invoiceBody(), KEY)
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Invoice saved")
            .jsonPath("$.data.number").isEqualTo("FAC-000001")
            .jsonPath("$.data.ncf").isEqualTo("B0100000001")
            .jsonPath("$.data.status").isEqualTo("ISSUED")
            .jsonPath("$.data.paymentStatus").isEqualTo("PENDING")
            .jsonPath("$.data.totals.total").isEqualTo("180.00")
            .jsonPath("$.data.lines[0].productType").isEqualTo("SERVICE")
            .jsonPath("$.data.lines[0].itbisExempt").isEqualTo(true)
            .jsonPath("$.data.lines[0].originalPrice").isEqualTo("120.00")
            .jsonPath("$.data.customerTaxId").isEqualTo("131000001");

        var request = created.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals(10, request.getInvoice().getCompanyId());
        assertTrue(request.getInvoice().getLines(0).getManualPrice());
        assertEquals(InvoiceReceiptType.INVOICE_RECEIPT_TYPE_CREDITO_FISCAL, request.getInvoice().getReceiptType());
        assertTrue(request.getInvoice().getLines(0).getItbisExempt());
        assertEquals(TOKEN, receivedAuthorization.getFirst());
    }

    @Test
    void aLineSaysItsSerials() {
        var body = invoiceBody();
        var line = line();
        line.put("serials", List.of("S1", "S2"));
        body.put("lines", List.of(line, line()));
        post(body, KEY).expectStatus().isCreated().expectBody().jsonPath("$.data.lines[0].serials[0]").isEqualTo("S1");
        assertEquals(List.of("S1", "S2"), created.getFirst().getInvoice().getLines(0).getSerialsList());

        for (Object wrong : List.of("S1", List.of(1))) {
            line.put("serials", wrong);
            post(body, KEY).expectStatus().isBadRequest();
        }
        assertEquals(1, created.size());
    }

    @Test
    void aLineCanSayItsUnit() {
        var body = invoiceBody();
        var line = line();
        line.put("unit", "BOX");
        body.put("lines", List.of(line, line()));
        post(body, KEY).expectStatus().isCreated();
        assertEquals(List.of("BOX", ""), created.getFirst().getInvoice().getLinesList().stream().map(InvoiceLineInput::getUnit).toList());
    }

    @Test
    void aLineCanSayItsLot() {
        var body = invoiceBody();
        var line = line();
        line.put("lot", "MAY");
        body.put("lines", List.of(line, line()));
        post(body, KEY).expectStatus().isCreated().expectBody().jsonPath("$.data.lines[0].lot").doesNotExist();
        assertEquals(List.of("MAY", ""),
            created.getFirst().getInvoice().getLinesList().stream().map(invoiceLineInput -> invoiceLineInput.getLot())
            .toList());
    }

    @Test
    void forwardsTheIncomeTypeAndOtherTaxes() {
        var body = invoiceBody();
        post(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.incomeType").isEqualTo("OPERATIONS");
        assertFalse(created.getFirst().getInvoice().hasTaxes());

        body.put("incomeType", "RENTAL");
        body.put("taxes", Map.of("selectiveTax", "1.00", "otherTaxes", "2.00", "legalTip", "18.00"));
        post(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.incomeType").isEqualTo("RENTAL")
            .jsonPath("$.data.taxes.selectiveTax").isEqualTo("1.00")
            .jsonPath("$.data.taxes.otherTaxes").isEqualTo("2.00")
            .jsonPath("$.data.taxes.legalTip").isEqualTo("18.00");

        body.put("incomeType", "SALARY");
        body.put("taxes", Map.of("tip", "18.00"));
        post(body, KEY).expectStatus().isBadRequest().expectBody().jsonPath("$.data").value(data -> {
            String text = (String) data;
            assertTrue(text.contains("incomeType: "), text);
            assertTrue(text.contains("taxes.tip: Field not allowed"), text);
        });
        assertEquals(2, created.size());
    }

    @Test
    void forwardsTheWarehouse() {
        var body = invoiceBody();
        body.put("warehouseId", KEY);
        post(body, KEY).expectStatus().isCreated().expectBody().jsonPath("$.data.warehouseId").isEqualTo(KEY);
        assertEquals(KEY, created.getFirst().getInvoice().getWarehouseId());

        body.put("warehouseId", "main");
        post(body, KEY).expectStatus().isBadRequest();
        assertEquals(1, created.size());
    }

    @Test
    void forwardsHowACashInvoiceWasPaid() {
        var body = invoiceBody();
        body.put("paymentCondition", "CASH");
        body.remove("dueDate");
        body.put("paymentMethod", "TRANSFER");
        body.put("paymentAccount", "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
        body.put("paymentReference", "TRX-9");
        post(body, KEY).expectStatus().isCreated();
        var invoice = created.getFirst().getInvoice();
        assertEquals("PAYMENT_METHOD_TRANSFER", invoice.getPaymentMethod().name());
        assertEquals("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b", invoice.getPaymentAccountId());
        assertEquals("TRX-9", invoice.getPaymentReference());

        body.put("paymentMethod", "BITCOIN");
        body.put("paymentAccount", "caja");
        post(body, KEY).expectStatus().isBadRequest();
        assertEquals(1, created.size());
    }

    @Test
    void aDraftHasNoNcfNorPaymentStatus() {
        var body = invoiceBody();
        body.put("status", "DRAFT");
        post(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.ncf").doesNotExist()
            .jsonPath("$.data.paymentStatus").doesNotExist()
            .jsonPath("$.data.balance").isEqualTo("0.00");
    }

    @Test
    void rejectsNcfUnknownPropertiesAndAMissingKeyWithoutCallingTheService() {
        var body = invoiceBody();
        body.put("ncf", "B0100000001");
        body.put("type", "PURCHASE");
        var badLine = line();
        badLine.put("itbisExempt", "true");
        badLine.put("unitCost", "1");
        body.put("lines", List.of(badLine));

        post(body, null).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").value(data -> {
                String text = (String) data;
                assertTrue(text.contains("Idempotency-Key: Required"), text);
                assertTrue(text.contains("ncf: Field not allowed"), text);
                assertTrue(text.contains("type: Field not allowed"), text);
                assertTrue(text.contains("lines[0].unitCost: Field not allowed"), text);
                assertTrue(text.contains("lines[0].itbisExempt: Must be true or false"), text);
            });
        assertTrue(created.isEmpty());
    }

    @Test
    void rejectsUnknownEnumValues() {
        var body = invoiceBody();
        body.put("receiptType", "B01");
        post(body, KEY).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").value(data -> assertTrue(((String) data)
                .contains("receiptType: Value not allowed")
                || ((String) data).contains("receiptType"), (String) data));
        assertTrue(created.isEmpty());
    }

    @Test
    void listsWithFiltersAndSummary() {
        webClient.get()
            .uri("/companies/10/invoices?status=PENDING&paymentCondition=CREDIT&from=2026-12-01&to=2026-12-31"
                + "&sort=issueDate&search=duarte&page=1&size=5")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.items[0].number").isEqualTo("FAC-000002")
            .jsonPath("$.data.items[0].dueDate").doesNotExist()
            .jsonPath("$.data.items[0].paymentStatus").isEqualTo("PAID")
            .jsonPath("$.data.summary.invoiced").isEqualTo("1180.00")
            .jsonPath("$.data.summary.count").isEqualTo(1);

        var request = listed.getFirst();
        assertEquals(InvoiceListStatus.INVOICE_LIST_STATUS_PENDING, request.getStatus());
        assertEquals(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT, request.getPaymentCondition());
        assertEquals(InvoiceSort.INVOICE_SORT_ISSUE_DATE_ASC, request.getSort());
        assertEquals("duarte", request.getQuery());
        assertEquals(1, request.getPage());
        assertEquals(5, request.getSize());
    }

    @Test
    void rejectsAnUnknownSortOrStatus() {
        webClient.get().uri("/companies/10/invoices?sort=total&status=ISSUED").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(listed.isEmpty());
    }

    @Test
    void updatesADraftWithItsVersion() {
        var body = invoiceBody();
        body.put("version", 3);
        webClient.put().uri("/companies/10/invoices/" + ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("$.data.version").isEqualTo(4);

        assertEquals(3, updated.getFirst().getVersion());
        assertEquals(ID, updated.getFirst().getInvoiceId());
    }

    private static Map<String, Object> creditNoteBody() {
        var body = new HashMap<String, Object>();
        body.put("invoiceVersion", 4);
        body.put("reason", "Mercancía defectuosa");
        body.put("restock", true);
        body.put("lines", List.of(Map.of("line", 0, "quantity", "1")));
        return body;
    }

    private WebTestClient.ResponseSpec askPrices(Map<String, Object> body) {
        return webClient.post().uri("/companies/10/invoices/prices").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void asksForTheListPricesOfACustomer() {
        askPrices(Map.of("customerId", CUSTOMER, "date", "2026-12-20", "lines", List.of(Map.of("productId", PRODUCT, "quantity", "10"))))
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].productId").isEqualTo(PRODUCT)
            .jsonPath("$.data[0].unitPrice").isEqualTo("40500.00")
            .jsonPath("$.data[0].priceListName").isEqualTo("Mayoristas 10");
        askPrices(Map.of("lines", List.of(Map.of("unitPrice", "1")))).expectStatus().isBadRequest();
    }

    private WebTestClient.ResponseSpec postCreditNote(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/invoices/" + ID + "/credit-notes").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    @Test
    void createsACreditNoteWithItsRefund() {
        var body = creditNoteBody();
        body.put("refundMethod", "CASH");
        body.put("refundAccount", PRODUCT);
        body.put("lines", List.of(Map.of("line", 0, "quantity", "1", "serials", List.of("S1"))));
        postCreditNote(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.lines[0].serials[0]").isEqualTo("S1")
            .jsonPath("$.data.number").isEqualTo("NC-000001")
            .jsonPath("$.data.ncf").isEqualTo("B0400000001")
            .jsonPath("$.data.totals.total").isEqualTo("90.00")
            .jsonPath("$.data.lines[0].line").isEqualTo(0)
            .jsonPath("$.data.lines[0].productName").isEqualTo("Instalación")
            .jsonPath("$.data.refundMethod").isEqualTo("CASH")
            .jsonPath("$.data.electronic").isEmpty();
        var sent = credited.getFirst();
        assertEquals(10, sent.getCompanyId());
        assertEquals(ID, sent.getInvoiceId());
        assertEquals(4, sent.getInvoiceVersion());
        assertEquals(KEY, sent.getIdempotencyKey());
        assertTrue(sent.getRestock());
        assertEquals("1", sent.getLines(0).getQuantity());
        assertEquals(List.of("S1"), sent.getLines(0).getSerialsList());
        assertEquals(PaymentMethod.PAYMENT_METHOD_CASH, sent.getRefundMethod());
    }

    @Test
    void rejectsACreditNoteWithoutKeyOrWithForeignFields() {
        postCreditNote(creditNoteBody(), null).expectStatus().isBadRequest();
        var body = creditNoteBody();
        body.put("total", "90.00");
        postCreditNote(body, KEY).expectStatus().isBadRequest();
        body = creditNoteBody();
        body.remove("restock");
        postCreditNote(body, KEY).expectStatus().isBadRequest();
        assertTrue(credited.isEmpty());
    }

    @Test
    void listsAndResendsCreditNotes() {
        webClient.get().uri("/companies/10/invoices/" + ID + "/credit-notes").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].id").isEqualTo(ID).jsonPath("$.data[0].refundMethod").isEmpty();
        webClient.post().uri("/companies/10/invoices/credit-notes/" + ID + "/electronic/resend")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk();
    }

    @Test
    void mapsServiceErrors() {
        var body = invoiceBody();
        body.put("version", 3);
        failWith.set(Status.ALREADY_EXISTS.withDescription("The invoice is already issued and cannot be edited"));
        webClient.put().uri("/companies/10/invoices/" + ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isEqualTo(409);

        failWith.set(Status.NOT_FOUND.withDescription("The invoice does not exist in the company"));
        webClient.get().uri("/companies/10/invoices/" + ID).header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();

        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permisos"));
        webClient.get().uri("/companies/10/invoices").header("Authorization", TOKEN).exchange()
            .expectStatus().isForbidden();
    }

    private final class Backend extends InvoiceServiceGrpc.InvoiceServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void findListPrices(com.sanigest.contract.billing.v1.FindListPricesRequest request,
                StreamObserver<com.sanigest.contract.billing.v1.FindListPricesResponse> observer) {
            var line = request.getLines(0);
            observer.onNext(com.sanigest.contract.billing.v1.FindListPricesResponse.newBuilder().addPrices(
                com.sanigest.contract.billing.v1.CustomerListPrice.newBuilder().setProductId(line.getProductId())
                    .setUnitPrice("40500.00").setPriceListId(ID).setPriceListName("Mayoristas " + line.getQuantity())).build());
            observer.onCompleted();
        }

        @Override
        public void createInvoice(CreateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
            created.add(request);
            if (failed(observer)) return;
            observer.onNext(response(request.getInvoice(), 0));
            observer.onCompleted();
        }

        @Override
        public void updateInvoice(UpdateInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
            updated.add(request);
            if (failed(observer)) return;
            observer.onNext(response(request.getInvoice(), request.getVersion() + 1));
            observer.onCompleted();
        }

        @Override
        public void getInvoice(GetInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(response(InvoiceInput.newBuilder().setStatus(InvoiceStatus.INVOICE_STATUS_DRAFT)
                .build(), 1));
            observer.onCompleted();
        }

        @Override
        public void listInvoices(ListInvoicesRequest request, StreamObserver<ListInvoicesResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListInvoicesResponse.newBuilder()
                .addInvoices(InvoiceSummary.newBuilder().setId(ID).setNumber("FAC-000002").setCustomerId(CUSTOMER)
                    .setCustomerName("Comercial Duarte SRL").setIssueDate("2026-12-20")
                    .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CASH)
                    .setTotal("1180.00").setBalance("0.00")
                    .setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PAID)
                    .setStatus(InvoiceStatus.INVOICE_STATUS_ISSUED))
                .setPage(InvoicePageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(1).setTotalPages(1))
                .setSummary(InvoiceTotals.newBuilder().setInvoiced("1180.00").setCollected("1180.00")
                    .setOutstanding("0.00").setCount(1))
                .build());
            observer.onCompleted();
        }

        @Override
        public void createCreditNote(CreateCreditNoteRequest request, StreamObserver<CreditNote> observer) {
            credited.add(request);
            if (failed(observer)) return;
            observer.onNext(note().setRefundMethod(request.getRefundMethod())
                .setRefundAccountId(request.getRefundAccountId()).setRefunded("90.00").build());
            observer.onCompleted();
        }

        @Override
        public void listCreditNotes(ListCreditNotesRequest request, StreamObserver<ListCreditNotesResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(ListCreditNotesResponse.newBuilder().addCreditNotes(note()).build());
            observer.onCompleted();
        }

        @Override
        public void resendCreditNote(ResendCreditNoteRequest request, StreamObserver<CreditNote> observer) {
            if (failed(observer)) return;
            observer.onNext(note().setId(request.getCreditNoteId()).build());
            observer.onCompleted();
        }

        private CreditNote.Builder note() {
            return CreditNote.newBuilder().setId(ID).setNumber("NC-000001").setNcf("B0400000001").setInvoiceId(ID)
                .setInvoiceNumber("FAC-000001").setInvoiceNcf("B0100000001").setIssueDate("2026-12-25")
                .setReason("Mercancía defectuosa").setRestocked(true).setSubtotal("100.00").setDiscount("10.00")
                .setItbis("0.00").setTotal("90.00").setRefunded("0.00")
                .addLines(CreditNoteLine.newBuilder().setLine(0).setCredited(
                    com.sanigest.contract.billing.v1.InvoiceLine.newBuilder().setProductId(PRODUCT)
                        .setProductName("Instalación").setProductType(InvoiceProductType.INVOICE_PRODUCT_TYPE_SERVICE)
                        .setQuantity("1").setUnitPrice("100.00").setDiscountPercent("10.00").setItbisRate("0.00")
                        .setItbisExempt(true).setSubtotal("100.00").setDiscount("10.00").setItbis("0.00")
                        .setTotal("90.00").addSerials("S1")));
        }

        private InvoiceResponse response(InvoiceInput input, long version) {
            boolean issued = input.getStatus() == InvoiceStatus.INVOICE_STATUS_ISSUED;
            var builder = InvoiceResponse.newBuilder().setCreatedAt(AT).setUpdatedAt(AT)
                .setId(ID).setCompanyId(10).setNumber("FAC-000001").setStatus(input.getStatus())
                .setReceiptType(InvoiceReceiptType.INVOICE_RECEIPT_TYPE_CREDITO_FISCAL)
                .setNcf(issued ? "B0100000001" : "")
                .setCustomerId(CUSTOMER).setCustomerName("Comercial Duarte SRL").setCustomerTaxId("131000001")
                .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT)
                .setIssueDate("2026-12-20").setDueDate("2027-01-19")
                .setSubtotal("200.00").setDiscount("20.00").setItbis("0.00").setTotal("180.00")
                .setBalance(issued ? "180.00" : "0.00")
                .setPaymentStatus(issued ? InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PENDING
                    : InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_UNSPECIFIED)
                .setCreatedBy("16e6b328-d953-4ebc-a277-c301a0ac182d")
                .setVersion(version).setWarehouseId(input.getWarehouseId())
                .setIncomeType(input.getIncomeType() == IncomeType.INCOME_TYPE_UNSPECIFIED
                    ? IncomeType.INCOME_TYPE_OPERATIONS : input.getIncomeType())
                .setTaxes(input.getTaxes())
                .addLines(com.sanigest.contract.billing.v1.InvoiceLine.newBuilder().setProductId(PRODUCT)
                    .setProductName("Instalación").setProductType(InvoiceProductType.INVOICE_PRODUCT_TYPE_SERVICE)
                    .setQuantity("2").setUnitPrice("100.00").setDiscountPercent("10.00").setItbisRate("0.00")
                    .setItbisExempt(true).setOriginalPrice("120.00").setSubtotal("200.00").setDiscount("20.00").setItbis("0.00")
                    .setTotal("180.00").addSerials("S1"));
            return builder.build();
        }
    }
}
