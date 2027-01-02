package com.sanigest.gateway.controllers.movement;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.*;
import com.sanigest.contract.billing.v1.MovementTaxType;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.MovementServiceClient;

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

/** Income and expenses against a simulated gRPC Billing Service: form of the requests, responses and errors. */
class MovementGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final String MOVEMENT = "00000000-0000-4000-a000-000000000001";
    private static final String KEY = "b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d";

    private static final String CASH = "00000000-0000-4000-b000-000000000001";
    private static final String PETTY = "00000000-0000-4000-b000-000000000002";

    private final List<ListMovementsRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<RegisterMovementRequest> registered = Collections.synchronizedList(new ArrayList<>());
    private final List<AttachSupportRequest> attached = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), MovementServiceClient.MAX_FILE_MESSAGE_BYTES,
            new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        var client = new MovementServiceClient(channel, Duration.ofSeconds(5));
        webClient = WebTestClient.bindToController(new MovementGatewayController(client),
                new MoneyAccountGatewayController(client))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webClient.get().uri("/companies/10/movements" + path).header("Authorization", TOKEN).exchange();
    }

    private WebTestClient.ResponseSpec post(Map<String, Object> body, String key) {
        var spec = webClient.post().uri("/companies/10/movements").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON);
        if (key != null) spec = spec.header("Idempotency-Key", key);
        return spec.bodyValue(body).exchange();
    }

    private static Map<String, Object> transfer() {
        var body = new HashMap<String, Object>();
        body.put("type", "INTERNAL_TRANSFER");
        body.put("date", "2026-12-23");
        body.put("concept", " Reposición de caja chica ");
        body.put("account", CASH);
        body.put("destinationAccount", PETTY);
        body.put("reference", null);
        body.put("amount", "5000.00");
        body.put("notes", null);
        return body;
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/movements").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/companies/10/movements/" + MOVEMENT).exchange().expectStatus().isUnauthorized();
        webClient.post().uri("/companies/10/movements").contentType(MediaType.APPLICATION_JSON).bodyValue(transfer())
            .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void listsTranslatingFiltersAndSummary() {
        get("?search=TRX&from=2026-12-01&to=2026-12-31&type=EXPENSE&origin=SUPPLIER_PAYMENT&method=CARD"
                + "&category=RENT&page=1&size=5")
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Movements retrieved")
            .jsonPath("$.data.totalElements").isEqualTo(1)
            .jsonPath("$.data.items[0].type").isEqualTo("INTERNAL_TRANSFER")
            .jsonPath("$.data.items[0].method").isEmpty()
            .jsonPath("$.data.items[0].category").isEmpty()
            .jsonPath("$.data.summary.net").isEqualTo("-25.00")
            .jsonPath("$.data.summary.openingBalance").isEmpty()
            .jsonPath("$.data.summary.closingBalance").isEqualTo("1070.00")
            .jsonPath("$.data.summary.byDay[0].day").isEqualTo("2026-12-23")
            .jsonPath("$.data.summary.expensesByCategory[0].category").isEqualTo("RENT")
            .jsonPath("$.data.summary.categories[0]").isEqualTo("RENT");

        var request = listed.getFirst();
        assertEquals("TRX", request.getQuery());
        assertEquals("2026-12-01", request.getFrom());
        assertEquals(MovementType.MOVEMENT_TYPE_EXPENSE, request.getType());
        assertEquals(MovementOrigin.MOVEMENT_ORIGIN_SUPPLIER_PAYMENT, request.getOrigin());
        assertEquals(PaymentMethod.PAYMENT_METHOD_CARD, request.getMethod());
        assertEquals(MovementCategory.MOVEMENT_CATEGORY_RENT, request.getCategory());
        assertEquals(1, request.getPage());
        assertEquals(5, request.getSize());
    }

    @Test
    void rejectsMalformedFilters() {
        get("?type=income").expectStatus().isBadRequest();
        get("?origin=OTHER").expectStatus().isBadRequest();
        get("?size=101").expectStatus().isBadRequest();
        get("?search=" + "a".repeat(101)).expectStatus().isBadRequest();
        assertTrue(listed.isEmpty());
    }

    @Test
    void readsTheDetail() {
        get("/" + MOVEMENT).expectStatus().isOk()
            .expectBody()
            .jsonPath("$.data.number").isEqualTo("MOV-000001")
            .jsonPath("$.data.account.name").isEmpty()
            .jsonPath("$.data.account.nameCode").isEqualTo("GENERAL_CASH")
            .jsonPath("$.data.destinationAccount.name").isEqualTo("Caja chica")
            .jsonPath("$.data.destinationAccount.nameCode").isEmpty()
            .jsonPath("$.data.destinationAccount.id").isEqualTo(PETTY)
            .jsonPath("$.data.party").isEmpty()
            .jsonPath("$.data.sourceId").isEmpty()
            .jsonPath("$.data.createdBy").isEqualTo("Carla Contable")
            .jsonPath("$.data.createdAt").isNotEmpty();
    }

    @Test
    void registersForwardingBodyAndKey() {
        post(transfer(), null).expectStatus().isBadRequest();
        post(transfer(), "no-uuid").expectStatus().isBadRequest();
        assertTrue(registered.isEmpty());

        post(transfer(), KEY).expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Movement recorded")
            .jsonPath("$.data.id").isEqualTo(MOVEMENT);
        var request = registered.getFirst();
        assertEquals("Reposición de caja chica", request.getConcept());
        assertEquals(CASH, request.getAccountId());
        assertEquals(PETTY, request.getDestinationAccountId());
        assertEquals(PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, request.getMethod());
        assertEquals("", request.getReference());
        assertEquals(KEY, request.getIdempotencyKey());
    }

    @Test
    void rejectsMalformedBodies() {
        var unknown = transfer();
        unknown.put("number", "MOV-1");
        post(unknown, KEY).expectStatus().isBadRequest();
        var account = transfer();
        account.put("account", "OTRO_BANCO");
        post(account, KEY).expectStatus().isBadRequest();
        var tax = transfer();
        tax.put("taxType", "IR18");
        post(tax, KEY).expectStatus().isBadRequest();
        var amount = transfer();
        amount.put("amount", 5000);
        post(amount, KEY).expectStatus().isBadRequest();
        assertTrue(registered.isEmpty());
    }

    @Test
    void aTaxPaymentSaysWhichTax() {
        var body = transfer();
        body.remove("destinationAccount");
        body.putAll(Map.of("type", "EXPENSE", "category", "TAX_PAYMENT", "method", "CASH", "taxType", "IR17"));
        post(body, KEY).expectStatus().isCreated().expectBody().jsonPath("$.data.taxType").isEqualTo("IR17");
        assertEquals(MovementTaxType.MOVEMENT_TAX_TYPE_IR17, registered.getFirst().getTaxType());
        get("/" + MOVEMENT).expectStatus().isOk().expectBody().jsonPath("$.data.taxType").isEmpty();
    }

    @Test
    void voidsWithAReason() {
        String path = "/companies/10/movements/" + MOVEMENT + "/void";
        webClient.post().uri(path).contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("reason", "x")).exchange()
            .expectStatus().isUnauthorized();
        voidIt(path, Map.of()).expectStatus().isBadRequest();
        voidIt(path, Map.of("reason", "x", "otro", "y")).expectStatus().isBadRequest();
        voidIt(path, Map.of("reason", " Duplicado ")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.voided").isEqualTo(true)
            .jsonPath("$.data.voidReason").isEqualTo("Duplicado")
            .jsonPath("$.data.voidedBy").isEqualTo("Ana")
            .jsonPath("$.data.voidedAt").isEqualTo("2027-01-15T08:00:00Z");
        failWith.set(Status.ALREADY_EXISTS.withDescription("The movement is already voided"));
        voidIt(path, Map.of("reason", "x")).expectStatus().isEqualTo(409);
    }

    private WebTestClient.ResponseSpec voidIt(String path, Map<String, Object> body) {
        return webClient.post().uri(path).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec attach(String query, String type, byte[] content) {
        return webClient.put().uri("/companies/10/movements/" + MOVEMENT + "/support" + query)
            .header("Authorization", TOKEN)
            .header("Content-Type", type).bodyValue(content).exchange();
    }

    @Test
    void forwardsFilesUpToFiveMegabytes() {
        byte[] largest = new byte[MovementGatewayController.MAX_SUPPORT_BYTES];
        largest[largest.length - 1] = 7;
        attach("?fileName=recibo.pdf", "application/pdf", largest).expectStatus().isOk().expectBody()
            .jsonPath("$.data.support.fileName").isEqualTo("recibo.pdf")
            .jsonPath("$.data.support.size").isEqualTo(largest.length);
        attach("?fileName=a.pdf", "application/pdf", new byte[largest.length + 1]).expectStatus().isEqualTo(413);
        attach("?fileName=a.html", "text/html", new byte[1]).expectStatus().isEqualTo(415);
        attach("", "application/pdf", new byte[1]).expectStatus().isBadRequest();
        assertEquals(1, attached.size());
        assertEquals(7, attached.getFirst().getContent().byteAt(largest.length - 1));
    }

    @Test
    void downloadsTheSupportWithoutLettingTheBrowserRenderIt() {
        webClient.get().uri("/companies/10/movements/" + MOVEMENT + "/support").exchange().expectStatus()
            .isUnauthorized();
        get("/" + MOVEMENT + "/support").expectStatus().isOk()
            .expectHeader().contentType("application/pdf")
            .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
            .expectHeader().value("Content-Disposition",
                candidate -> assertTrue(candidate.startsWith("attachment;"), candidate))
            .expectBody(byte[].class).isEqualTo(new byte[] {1, 2, 3});
        failWith.set(Status.NOT_FOUND.withDescription("The movement has no document"));
        get("/" + MOVEMENT + "/support").expectStatus().isNotFound().expectBody().jsonPath("$.success").isEqualTo(false);
    }

    private static volatile String exportLanguage;

    @Test
    void exportsTheFilterAsCsv() {
        get("/export?type=EXPENSE&from=2026-12-01&language=en-US").expectStatus().isOk()
            .expectHeader().contentType("text/csv;charset=UTF-8")
            .expectBody(byte[].class).isEqualTo(new byte[] {4, 5});
        assertEquals(MovementType.MOVEMENT_TYPE_EXPENSE, listed.getFirst().getType());
        assertEquals("2026-12-01", listed.getFirst().getFrom());
        assertEquals("en-US", exportLanguage);
        for (String bad : List.of("?type=x&language=es-DO", "", "?language=fr-FR", "?category=Alquiler&language=es-DO")) {
            get("/export" + bad).expectStatus().isBadRequest();
        }
        failWith.set(Status.INVALID_ARGUMENT.withDescription("Hay 5,001 movimientos"));
        get("/export?language=es-DO").expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo("Hay 5,001 movimientos");
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.NOT_FOUND.withDescription("The movement does not exist in the company"));
        get("/" + MOVEMENT).expectStatus().isNotFound();
        failWith.set(Status.PERMISSION_DENIED.withDescription("denied"));
        get("").expectStatus().isForbidden();
        failWith.set(Status.INVALID_ARGUMENT.withDescription("date: dateInFuture"));
        post(transfer(), KEY).expectStatus().isBadRequest();
        failWith.set(Status.DEADLINE_EXCEEDED);
        post(transfer(), KEY).expectStatus().isEqualTo(504);
    }

    @Test
    void managesAccounts() {
        webClient.get().uri("/companies/10/money-accounts").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/companies/10/money-accounts").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].id").isEqualTo(CASH)
            .jsonPath("$.data[0].name").isEmpty()
            .jsonPath("$.data[0].nameCode").isEqualTo("GENERAL_CASH")
            .jsonPath("$.data[0].type").isEqualTo("CASH")
            .jsonPath("$.data[0].active").isEqualTo(true);

        account("", Map.of("name", "Banco BHD", "type", "BANK")).expectStatus().isCreated()
            .expectBody().jsonPath("$.data.name").isEqualTo("Banco BHD");
        account("/" + CASH, Map.of("name", "Caja", "type", "CASH", "active", false)).expectStatus().isOk()
            .expectBody().jsonPath("$.data.active").isEqualTo(false);
        // billing-service decides whether the account can be without a name of its own.
        account("/" + CASH, Map.of("type", "CASH", "active", true)).expectStatus().isOk()
            .expectBody().jsonPath("$.data.name").isEmpty();
        account("", Map.of("type", "BANK")).expectStatus().isBadRequest();

        account("", Map.of("name", "X", "type", "OTRO")).expectStatus().isBadRequest();
        account("", Map.of("name", "X", "type", "BANK", "active", true)).expectStatus().isBadRequest();
        account("/" + CASH, Map.of("name", "X", "type", "BANK")).expectStatus().isBadRequest();
        failWith.set(Status.ALREADY_EXISTS.withDescription("There is already an account with that name"));
        account("", Map.of("name", "Banco BHD", "type", "BANK")).expectStatus().isEqualTo(409);
    }

    @Test
    void readsBalancesAndSetsTheStartingOne() {
        webClient.get().uri("/companies/10/money-accounts/balances").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/companies/10/money-accounts/balances?from=2026-12-01&to=2026-12-31")
            .header("Authorization", TOKEN).exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].id").isEqualTo(CASH)
            .jsonPath("$.data[0].nameCode").isEqualTo("GENERAL_CASH")
            .jsonPath("$.data[0].openingBalance").isEqualTo("2026-12-01")
            .jsonPath("$.data[0].closingBalance").isEqualTo("2026-12-31")
            .jsonPath("$.data[0].startingBalance").isEmpty()
            .jsonPath("$.data[0].startingDate").isEmpty();

        String path = "/" + CASH + "/starting-balance";
        account(path, Map.of("amount", "1000.00", "date", "2026-12-01")).expectStatus().isOk().expectBody()
            .jsonPath("$.data.id").isEqualTo(CASH)
            .jsonPath("$.data.startingBalance").isEqualTo("1000.00")
            .jsonPath("$.data.startingDate").isEqualTo("2026-12-01");
        account(path, Map.of("amount", "1000.00")).expectStatus().isBadRequest();
        account(path, Map.of("amount", "1.00", "date", "2026-12-01", "x", "y")).expectStatus().isBadRequest();
        failWith.set(Status.PERMISSION_DENIED.withDescription("denied"));
        account(path, Map.of("amount", "1.00", "date", "2026-12-01")).expectStatus().isForbidden();
    }

    /** POST without a path; PUT with it. */
    private WebTestClient.ResponseSpec account(String path, Map<String, Object> body) {
        return (path.isEmpty() ? webClient.post() : webClient.put()).uri("/companies/10/money-accounts" + path)
            .header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private static Movement row() {
        return Movement.newBuilder().setId(MOVEMENT).setNumber("MOV-000001").setDate("2026-12-23")
            .setConcept("Reposición de caja chica").setType(MovementType.MOVEMENT_TYPE_INTERNAL_TRANSFER)
            .setOrigin(MovementOrigin.MOVEMENT_ORIGIN_MANUAL).setAmount("5000.00").build();
    }

    private static MovementDetailResponse detail() {
        return MovementDetailResponse.newBuilder().setMovement(row())
            .setAccount(MoneyAccountRef.newBuilder().setId(CASH).setNameCode(MoneyAccountName.MONEY_ACCOUNT_NAME_GENERAL_CASH))
            .setDestinationAccount(MoneyAccountRef.newBuilder().setId(PETTY).setName("Caja chica")).setCreatedBy("Carla Contable")
            .setCreatedAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000)).build();
    }

    private final class Backend extends MovementServiceGrpc.MovementServiceImplBase {

        private <T> void reply(StreamObserver<T> observer, T response) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            observer.onNext(response);
            observer.onCompleted();
        }

        @Override
        public void listMovements(ListMovementsRequest request, StreamObserver<ListMovementsResponse> observer) {
            listed.add(request);
            reply(observer, ListMovementsResponse.newBuilder().addMovements(row())
                .setPage(InvoicePageInfo.newBuilder().setPage(1).setSize(5).setTotalElements(1).setTotalPages(1))
                .setSummary(MovementSummary.newBuilder().setIncome("0.00").setExpense("25.00").setNet("-25.00")
                    .addByDay(MovementDayFlow.newBuilder().setDay("2026-12-23").setIncome("0.00").setExpense("25.00"))
                    .addExpensesByCategory(MovementCategoryTotal.newBuilder().setCategory(MovementCategory.MOVEMENT_CATEGORY_RENT).setTotal("25.00"))
                    .addCategories(MovementCategory.MOVEMENT_CATEGORY_RENT).setClosingBalance("1070.00"))
                .build());
        }

        @Override
        public void getMovement(GetMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
            reply(observer, detail());
        }

        @Override
        public void registerMovement(RegisterMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
            registered.add(request);
            reply(observer, detail().toBuilder().setTaxType(request.getTaxType()).build());
        }

        @Override
        public void voidMovement(VoidMovementRequest request, StreamObserver<MovementDetailResponse> observer) {
            reply(observer, detail().toBuilder().setMovement(row().toBuilder().setVoided(true))
                .setVoidReason(request.getReason()).setVoidedBy("Ana")
                .setVoidedAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000)).build());
        }

        @Override
        public void attachSupport(AttachSupportRequest request, StreamObserver<MovementDetailResponse> observer) {
            attached.add(request);
            reply(observer, detail().toBuilder().setSupport(MovementSupport.newBuilder().setFileName(request.getFileName())
                .setContentType(request.getContentType()).setSize(request.getContent().size()).setUploadedBy("Ana")
                .setUploadedAt(com.google.protobuf.Timestamp.newBuilder().setSeconds(1800000000))).build());
        }

        @Override
        public void getSupport(GetMovementRequest request, StreamObserver<SupportFile> observer) {
            reply(observer, SupportFile.newBuilder().setFileName("recibo.pdf").setContentType("application/pdf")
                .setContent(com.google.protobuf.ByteString.copyFrom(new byte[] {1, 2, 3})).build());
        }

        @Override
        public void exportMovements(ExportMovementsRequest request, StreamObserver<MovementExport> observer) {
            listed.add(request.getFilter());
            exportLanguage = request.getLanguage();
            reply(observer, MovementExport.newBuilder()
                .setContent(com.google.protobuf.ByteString.copyFrom(new byte[] {4, 5})).build());
        }

        @Override
        public void listMoneyAccounts(ListMoneyAccountsRequest request,
                StreamObserver<ListMoneyAccountsResponse> observer) {
            reply(observer, ListMoneyAccountsResponse.newBuilder().addAccounts(MoneyAccount.newBuilder().setId(CASH)
                .setNameCode(MoneyAccountName.MONEY_ACCOUNT_NAME_GENERAL_CASH).setType(MoneyAccountType.MONEY_ACCOUNT_TYPE_CASH).setActive(true)).build());
        }

        /** Returns the requested period as balances, to check that it is forwarded. */
        @Override
        public void listAccountBalances(ListAccountBalancesRequest request,
                StreamObserver<ListAccountBalancesResponse> observer) {
            reply(observer, ListAccountBalancesResponse.newBuilder().addBalances(AccountBalance.newBuilder()
                .setAccount(cash()).setOpeningBalance(request.getFrom()).setClosingBalance(request.getTo())).build());
        }

        @Override
        public void setStartingBalance(SetStartingBalanceRequest request, StreamObserver<AccountBalance> observer) {
            reply(observer, AccountBalance.newBuilder().setAccount(cash().setId(request.getAccountId()))
                .setStartingBalance(request.getAmount()).setStartingDate(request.getDate()).build());
        }

        private static MoneyAccount.Builder cash() {
            return MoneyAccount.newBuilder().setId(CASH).setNameCode(MoneyAccountName.MONEY_ACCOUNT_NAME_GENERAL_CASH)
                .setType(MoneyAccountType.MONEY_ACCOUNT_TYPE_CASH).setActive(true);
        }

        @Override
        public void createMoneyAccount(CreateMoneyAccountRequest request, StreamObserver<MoneyAccount> observer) {
            reply(observer, MoneyAccount.newBuilder().setId(PETTY).setName(request.getName())
                .setType(request.getType()).setActive(true).build());
        }

        @Override
        public void updateMoneyAccount(UpdateMoneyAccountRequest request, StreamObserver<MoneyAccount> observer) {
            reply(observer, MoneyAccount.newBuilder().setId(request.getAccountId()).setName(request.getName())
                .setType(request.getType()).setActive(request.getActive()).build());
        }
    }
}
