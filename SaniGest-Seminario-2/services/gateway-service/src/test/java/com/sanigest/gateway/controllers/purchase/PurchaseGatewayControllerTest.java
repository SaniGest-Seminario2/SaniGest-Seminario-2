package com.sanigest.gateway.controllers.purchase;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.purchasing.PurchaseServiceClient;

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
 * {@code /companies/{companyId}/purchases} against a simulated gRPC Purchasing Service: form of the request per type,
 * Idempotency-Key header, forwarding of the Authorization header and mapping of the response and of the errors.
 */
class PurchaseGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String ID = "00000000-0000-4000-b000-000100000011";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";
    private static final String SUPPLIER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String PRODUCT = "7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d";

    private final List<CreatePurchaseRequest> created = Collections.synchronizedList(new ArrayList<>());
    private final List<UpdatePurchaseRequest> updated = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterReceptionRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterSupplierNoteRequest> noted = Collections.synchronizedList(new ArrayList<>());
    private final List<ListPurchasesRequest> listed = Collections.synchronizedList(new ArrayList<>());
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
                new PurchaseGatewayController(new PurchaseServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static Map<String, Object> purchaseBody() {
        var line = new HashMap<String, Object>();
        line.put("productId", PRODUCT);
        line.put("quantity", "2");
        line.put("unit", "BOX");
        line.put("unitCost", "100.00");
        line.put("discountPercent", "10");
        line.put("itbisRate", "18");
        var body = new HashMap<String, Object>();
        body.put("type", "PURCHASE");
        body.put("supplierId", SUPPLIER);
        body.put("documentDate", "2026-03-10");
        body.put("receiptType", "CREDITO_FISCAL");
        body.put("ncf", "B0100000001");
        body.put("paymentCondition", "CREDIT");
        body.put("dueDate", "2026-04-09");
        body.put("status", "REGISTERED");
        body.put("receptionStatus", "PENDING");
        body.put("lines", List.of(line));
        return body;
    }

    private WebTestClient.ResponseSpec post(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/purchases").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/purchases").exchange().expectStatus().isUnauthorized();
        assertTrue(listed.isEmpty());
    }

    @Test
    void createsForwardingTheBodyTheKeyAndTheAuthorization() {
        post(purchaseBody(), KEY)
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Operation saved")
            .jsonPath("$.data.number").isEqualTo("CMP-000001")
            .jsonPath("$.data.type").isEqualTo("PURCHASE")
            .jsonPath("$.data.paymentStatus").isEqualTo("PENDING")
            .jsonPath("$.data.receptionStatus").isEqualTo("PENDING")
            .jsonPath("$.data.assetCategory").doesNotExist()
            .jsonPath("$.data.expense").doesNotExist()
            .jsonPath("$.data.lines[0].productName").isEqualTo("Papel bond")
            .jsonPath("$.data.lines[0].description").doesNotExist()
            .jsonPath("$.data.costType").isEqualTo("COST_OF_SALES")
            .jsonPath("$.data.goodsAmount").isEqualTo("180.00")
            .jsonPath("$.data.servicesAmount").isEqualTo("0.00")
            .jsonPath("$.data.total").isEqualTo("212.40");

        assertEquals(List.of(TOKEN), receivedAuthorization);
        var request = created.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals(10, request.getPurchase().getCompanyId());
        assertEquals(PurchaseType.PURCHASE_TYPE_PURCHASE, request.getPurchase().getType());
        assertEquals(PaymentCondition.PAYMENT_CONDITION_CREDIT, request.getPurchase().getPaymentCondition());
        assertEquals("100.00", request.getPurchase().getLines(0).getUnitCost());
        assertEquals("BOX", request.getPurchase().getLines(0).getUnit());
        assertFalse(request.getPurchase().hasExpense());
    }

    @Test
    void listsTheReceptionsOfAPurchase() {
        webClient.get().uri("/companies/10/purchases/" + ID + "/receptions").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.receptionStatus").isEqualTo("PARTIAL")
            .jsonPath("$.data.purchaseVersion").isEqualTo(3)
            .jsonPath("$.data.products[0].pending").isEqualTo("1.5")
            .jsonPath("$.data.receptions[0].number").isEqualTo("RCP-000001")
            .jsonPath("$.data.receptions[0].notes").doesNotExist();
        webClient.get().uri("/companies/10/purchases/" + ID + "/receptions").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void registersAReceptionForwardingQuantitiesVersionAndKey() {
        var body = new HashMap<String, Object>(Map.of("receptionDate", "2026-03-12", "purchaseVersion", 2,
            "lines", List.of(Map.of("productId", PRODUCT, "quantity", "0.5"))));
        reception(body, KEY).expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Reception recorded")
            .jsonPath("$.data.reception.lines[0].quantity").isEqualTo("0.5")
            .jsonPath("$.data.reception.lines[0].lot").isEqualTo("MAY")
            .jsonPath("$.data.reception.lines[0].expiresOn").isEqualTo("2027-05-31")
            .jsonPath("$.data.purchase.receptionStatus").isEqualTo("PARTIAL");
        var request = received.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals(2, request.getPurchaseVersion());
        assertEquals(PRODUCT, request.getLines(0).getProductId());

        assertEquals("", request.getWarehouseId());

        body.put("warehouseId", PRODUCT);
        body.put("lines", List.of(Map.of("productId", PRODUCT, "quantity", "0.5", "lot", "MAY", "expiresOn", "2027-05-31")));
        reception(body, KEY).expectStatus().isCreated();
        assertEquals("MAY 2027-05-31", received.getLast().getLines(0).getLot() + " " + received.getLast().getLines(0).getExpiresOn());
        assertEquals(PRODUCT, received.getLast().getWarehouseId());
        body.put("lines", List.of(Map.of("productId", PRODUCT, "quantity", "2", "serials", List.of("S1", "S2"))));
        reception(body, KEY).expectStatus().isCreated().expectBody().jsonPath("$.data.reception.lines[0].serials[0]").isEqualTo("S1");
        assertEquals(List.of("S1", "S2"), received.removeLast().getLines(0).getSerialsList());
        body.put("warehouseId", "main");
        reception(body, KEY).expectStatus().isBadRequest();
        body.remove("warehouseId");

        reception(body, null).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("Idempotency-Key: Required");
        body.put("lines", List.of(Map.of("productId", PRODUCT, "quantity", 1, "unitCost", "5.00")));
        reception(body, KEY).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("lines[0].unitCost: Field not allowed; lines[0].quantity: Must be text");
        assertEquals(2, received.size());
    }

    private WebTestClient.ResponseSpec reception(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/purchases/" + ID + "/receptions").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec note(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/purchases/" + ID + "/supplier-notes")
            .header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    @Test
    void registersASupplierNoteForwardingItsAmountsAndReturnedGoods() {
        var body = new HashMap<String, Object>(Map.of("kind", "CREDIT", "ncf", "B0400000001", "noteDate", "2026-03-15",
            "reason", "Dañada", "goodsAmount", "50.00", "itbis", "9.00", "purchaseVersion", 3,
            "returned", List.of(Map.of("productId", PRODUCT, "quantity", "0.5", "serials", List.of("S1")))));
        note(body, KEY).expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Note recorded")
            .jsonPath("$.data.number").isEqualTo("NPR-000001")
            .jsonPath("$.data.kind").isEqualTo("CREDIT")
            .jsonPath("$.data.paymentMethod").doesNotExist()
            .jsonPath("$.data.returned[0].quantity").isEqualTo("0.5");
        var request = noted.getFirst();
        assertEquals(KEY, request.getIdempotencyKey());
        assertEquals(SupplierNoteKind.SUPPLIER_NOTE_KIND_CREDIT, request.getKind());
        assertEquals(List.of("S1"), request.getReturned(0).getSerialsList());
        assertEquals("50.00", request.getGoodsAmount());
        assertEquals("", request.getServicesAmount());
        assertEquals(3, request.getPurchaseVersion());
        assertEquals(PRODUCT, request.getReturned(0).getProductId());

        note(body, null).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("Idempotency-Key: Required");
        body.put("warehouseId", PRODUCT);
        body.put("taxes", Map.of("legalTip", "5.00"));
        note(body, KEY).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.taxes.legalTip").isEqualTo("5.00")
            .jsonPath("$.data.taxes.selectiveTax").isEqualTo("0.00");
        assertEquals("5.00", noted.getLast().getTaxes().getLegalTip());
        assertEquals(PRODUCT, noted.getLast().getWarehouseId());
        assertEquals("", noted.getLast().getTaxes().getOtherTaxes());
        body.put("taxes", Map.of("itbisToCost", "1.00"));
        note(body, KEY).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("taxes.itbisToCost: Field not allowed");
        body.remove("taxes");
        body.put("kind", "REFUND");
        body.put("total", "59.00");
        note(body, KEY).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("total: Field not allowed; kind: Value not allowed. Values: CREDIT, DEBIT");
        assertEquals(2, noted.size());
    }

    @Test
    void listsTheNotesAndWhatCanStillBeReturned() {
        webClient.get().uri("/companies/10/purchases/" + ID + "/supplier-notes").header("Authorization", TOKEN)
            .exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.purchaseVersion").isEqualTo(4)
            .jsonPath("$.data.notes[0].total").isEqualTo("59.00")
            .jsonPath("$.data.returnable[0].quantity").isEqualTo("1.5");
        webClient.get().uri("/companies/10/purchases/" + ID + "/supplier-notes").exchange().expectStatus()
            .isUnauthorized();
    }

    @Test
    void idempotencyKeyIsRequiredAndMustBeAUuid() {
        post(purchaseBody(), null).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("Idempotency-Key: Required");
        post(purchaseBody(), "abc").expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("Idempotency-Key: Must be a valid UUID");
        assertTrue(created.isEmpty());
    }

    @Test
    void rejectsPropertiesOfAnotherTypeAndReportsLinePaths() {
        var body = purchaseBody();
        body.put("assetCategory", "FURNITURE");
        body.put("expense", Map.of("concept", "x"));
        body.put("servicesAmount", "10.00");
        body.put("lines", List.of(Map.of("description", "Escritorio", "quantity", 2), "no-es-objeto"));
        post(body, KEY).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("assetCategory: Field not allowed; expense: Field not allowed; servicesAmount: Field not allowed; lines[1]: Must be an object; lines[0].description: Field not allowed; lines[0].quantity: Must be text");
        assertTrue(created.isEmpty());
    }

    @Test
    void expenseBlockIsForwarded() {
        var body = new HashMap<String, Object>();
        body.put("type", "EXPENSE");
        body.put("supplierId", SUPPLIER);
        body.put("documentDate", "2026-03-10");
        body.put("receiptType", "CONSUMO");
        body.put("paymentCondition", "CASH");
        body.put("paymentMethod", "CHECK");
        body.put("paymentAccount", "5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
        body.put("paymentReference", "CHK-1");
        body.put("status", "DRAFT");
        body.put("expense", Map.of("category", "RENT", "concept", "Alquiler", "amount", "25000.00",
            "itbisRate", "18"));
        body.put("costType", "LEASES");
        body.put("servicesAmount", "20000.00");
        body.put("taxes", Map.of("legalTip", "2500.00", "itbisToCost", "4500.00"));
        post(body, KEY).expectStatus().isCreated()
            .expectBody().jsonPath("$.data.costType").isEqualTo("LEASES");
        var purchase = created.getFirst().getPurchase();
        assertEquals("20000.00", purchase.getServicesAmount());
        assertEquals("2500.00", purchase.getTaxes().getLegalTip());
        assertEquals("4500.00", purchase.getTaxes().getItbisToCost());
        assertEquals("", purchase.getTaxes().getSelectiveTax());
        assertEquals("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b", purchase.getPaymentAccountId());
        assertEquals("SUPPLIER_PAYMENT_METHOD_CHECK", purchase.getPaymentMethod().name());
        assertEquals("CHK-1", purchase.getPaymentReference());
        var expense = purchase.getExpense();
        assertEquals(ExpenseCategory.EXPENSE_CATEGORY_RENT, expense.getCategory());
        assertEquals("25000.00", expense.getAmount());

        body.put("taxes", Map.of("legalTip", 10, "tip", "1"));
        post(body, KEY).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("taxes.tip: Field not allowed; taxes.legalTip: Must be text");
        body.remove("taxes");

        body.put("expense", Map.of("category", "LUZ"));
        post(body, KEY).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").value(details ->
                assertTrue(details.toString().startsWith("expense.category: Value not allowed")));
    }

    @Test
    void listForwardsFiltersAndReturnsTheSummary() {
        webClient.get().uri("/companies/10/purchases?search=luz&type=EXPENSE&status=DRAFT&from=2026-01-01&to=2026-03-31"
                + "&sort=documentDate&page=1&size=5")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.items[0].number").isEqualTo("CMP-000002")
            .jsonPath("$.data.items[0].paymentStatus").doesNotExist()
            .jsonPath("$.data.items[0].status").isEqualTo("DRAFT")
            .jsonPath("$.data.summary.expenses").isEqualTo("1180.00")
            .jsonPath("$.data.totalElements").isEqualTo(1);
        var request = listed.getFirst();
        assertEquals("luz", request.getQuery());
        assertEquals(PurchaseType.PURCHASE_TYPE_EXPENSE, request.getType());
        assertEquals(PurchaseListStatus.PURCHASE_LIST_STATUS_DRAFT, request.getStatus());
        assertEquals("2026-01-01", request.getFrom());
        assertEquals(PurchaseSort.PURCHASE_SORT_DOCUMENT_DATE_ASC, request.getSort());
        assertEquals(5, request.getSize());
    }

    @Test
    void invalidListFiltersAreRejected() {
        webClient.get().uri("/companies/10/purchases?type=OTRO&sort=-number").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("type: Value not allowed. Values: PURCHASE, EXPENSE, ASSET; sort: Value not allowed. Values: -documentDate, documentDate");
        assertTrue(listed.isEmpty());
    }

    @Test
    void updateRequiresTheVersionAndMapsConflicts() {
        var body = purchaseBody();
        webClient.put().uri("/companies/10/purchases/" + ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("version: Required");

        body.put("version", 3);
        webClient.put().uri("/companies/10/purchases/" + ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isOk();
        assertEquals(3, updated.getFirst().getVersion());
        assertEquals(ID, updated.getFirst().getPurchaseId());

        failWith.set(Status.ALREADY_EXISTS.withDescription("The record is already registered and cannot be edited"));
        webClient.put().uri("/companies/10/purchases/" + ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange()
            .expectStatus().isEqualTo(409);
    }

    @Test
    void serviceValidationErrorsAreA400WithDetails() {
        failWith.set(Status.INVALID_ARGUMENT.withDescription("lines[0].productId: productNotFound"));
        post(purchaseBody(), KEY).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("lines[0].productId: The product doesn’t exist in the company");
    }

    private final class Backend extends PurchaseServiceGrpc.PurchaseServiceImplBase {

        private boolean failed(StreamObserver<?> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return true;
            }
            return false;
        }

        @Override
        public void createPurchase(CreatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
            created.add(request);
            if (failed(observer)) return;
            observer.onNext(response(request.getPurchase(), 0));
            observer.onCompleted();
        }

        @Override
        public void updatePurchase(UpdatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
            updated.add(request);
            if (failed(observer)) return;
            observer.onNext(response(request.getPurchase(), request.getVersion() + 1));
            observer.onCompleted();
        }

        @Override
        public void getPurchase(GetPurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
            if (failed(observer)) return;
            observer.onNext(response(PurchaseInput.newBuilder().setType(PurchaseType.PURCHASE_TYPE_PURCHASE)
                .setStatus(PurchaseStatus.PURCHASE_STATUS_DRAFT).build(), 1));
            observer.onCompleted();
        }

        @Override
        public void listPurchases(ListPurchasesRequest request, StreamObserver<ListPurchasesResponse> observer) {
            listed.add(request);
            if (failed(observer)) return;
            observer.onNext(ListPurchasesResponse.newBuilder()
                .addPurchases(PurchaseSummary.newBuilder().setId(ID).setNumber("CMP-000002").setConcept("Luz")
                    .setSupplierId(SUPPLIER).setSupplierName("Edesur").setDocumentDate("2026-03-10")
                    .setType(PurchaseType.PURCHASE_TYPE_EXPENSE).setTotal("1180.00").setBalance("0.00")
                    .setStatus(PurchaseStatus.PURCHASE_STATUS_DRAFT))
                .setPage(PageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize())
                    .setTotalElements(1).setTotalPages(1))
                .setSummary(PurchaseTotals.newBuilder().setPurchases("0.00").setExpenses("1180.00")
                    .setAssets("0.00").setOutstanding("0.00").setPaid("1180.00").setTotal("1180.00"))
                .build());
            observer.onCompleted();
        }

        @Override
        public void listReceptions(ListReceptionsRequest request, StreamObserver<PurchaseReceptions> observer) {
            if (failed(observer)) return;
            observer.onNext(receptions());
            observer.onCompleted();
        }

        @Override
        public void registerReception(RegisterReceptionRequest request,
                StreamObserver<RegisterReceptionResponse> observer) {
            received.add(request);
            if (failed(observer)) return;
            observer.onNext(RegisterReceptionResponse.newBuilder().setReception(receptions().getReceptions(0))
                .setDetail(receptions()).build());
            observer.onCompleted();
        }

        @Override
        public void listSupplierNotes(ListSupplierNotesRequest request, StreamObserver<SupplierNotes> observer) {
            if (failed(observer)) return;
            observer.onNext(SupplierNotes.newBuilder().setPurchaseId(ID).setPurchaseVersion(4).addNotes(supplierNote())
                .addReturnable(ReturnableProduct.newBuilder().setProductId(PRODUCT).setProductName("Papel bond")
                    .setQuantity("1.5")).build());
            observer.onCompleted();
        }

        @Override
        public void registerSupplierNote(RegisterSupplierNoteRequest request, StreamObserver<SupplierNote> observer) {
            noted.add(request);
            if (failed(observer)) return;
            observer.onNext(supplierNote());
            observer.onCompleted();
        }

        private SupplierNote supplierNote() {
            return SupplierNote.newBuilder().setCreatedAt(AT).setId(KEY).setNumber("NPR-000001")
                .setKind(SupplierNoteKind.SUPPLIER_NOTE_KIND_CREDIT).setNcf("B0400000001").setNoteDate("2026-03-15")
                .setReason("Dañada").setGoodsAmount("50.00").setServicesAmount("0.00").setItbis("9.00")
                .setTotal("59.00").setSettled("0.00")
                .setTaxes(AddedTaxes.newBuilder().setSelectiveTax("0.00").setOtherTaxes("0.00").setLegalTip("5.00")).setCreatedBy("Luis Gómez")
                .addReturned(ReceptionLine.newBuilder().setProductId(PRODUCT).setProductName("Papel bond")
                    .setQuantity("0.5")).build();
        }

        private PurchaseReceptions receptions() {
            return PurchaseReceptions.newBuilder().setPurchaseId(ID).setPurchaseVersion(3)
                .setReceptionStatus(ReceptionStatus.RECEPTION_STATUS_PARTIAL)
                .addProducts(ReceptionProduct.newBuilder().setProductId(PRODUCT).setProductName("Papel bond")
                    .setOrdered("2").setReceived("0.5").setPending("1.5"))
                .addReceptions(Reception.newBuilder().setCreatedAt(AT).setId(KEY).setNumber("RCP-000001").setReceptionDate("2026-03-12")
                    .setCreatedBy("Luis Gómez").addLines(ReceptionLine.newBuilder().setProductId(PRODUCT)
                        .setProductName("Papel bond").setQuantity("0.5").setLot("MAY").setExpiresOn("2027-05-31").addSerials("S1")))
                .build();
        }

        private PurchaseResponse response(PurchaseInput input, long version) {
            var registered = input.getStatus() == PurchaseStatus.PURCHASE_STATUS_REGISTERED;
            var builder = PurchaseResponse.newBuilder().setCreatedAt(AT).setUpdatedAt(AT)
                .setId(ID).setCompanyId(10).setNumber("CMP-000001").setType(input.getType())
                .setStatus(input.getStatus()).setSupplierId(SUPPLIER).setSupplierName("Distribuidora Sol")
                .setDocumentDate("2026-03-10").setReceiptType(ReceiptType.RECEIPT_TYPE_CREDITO_FISCAL)
                .setPaymentCondition(PaymentCondition.PAYMENT_CONDITION_CREDIT).setDueDate("2026-04-09")
                .setReceptionStatus(input.getReceptionStatus())
                .setCostType(input.getCostType() == CostType.COST_TYPE_UNSPECIFIED ? CostType.COST_TYPE_COST_OF_SALES
                    : input.getCostType()).setGoodsAmount("180.00").setServicesAmount("0.00")
                .setSubtotal("200.00").setDiscount("20.00").setItbis("32.40").setTotal("212.40")
                .setBalance(registered ? "212.40" : "0.00")
                .setPaymentStatus(registered ? PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_PENDING
                    : PurchasePaymentStatus.PURCHASE_PAYMENT_STATUS_UNSPECIFIED)
                .setWarehouseId(input.getWarehouseId())
                .setCreatedBy("16e6b328-d953-4ebc-a277-c301a0ac182d").setVersion(version);
            if (input.getType() == PurchaseType.PURCHASE_TYPE_EXPENSE) {
                builder.setExpense(Expense.newBuilder().setCategory(input.getExpense().getCategory())
                    .setConcept(input.getExpense().getConcept()).setAmount("25000.00").setItbisRate("18.00")
                    .setItbis("4500.00").setTotal("29500.00"));
            } else {
                builder.addLines(PurchaseLine.newBuilder().setProductId(PRODUCT).setProductName("Papel bond")
                    .setQuantity("2").setUnitCost("100.00").setDiscountPercent("10.00").setItbisRate("18.00")
                    .setSubtotal("200.00").setDiscount("20.00").setItbis("32.40").setTotal("212.40"));
            }
            return builder.build();
        }
    }
}
