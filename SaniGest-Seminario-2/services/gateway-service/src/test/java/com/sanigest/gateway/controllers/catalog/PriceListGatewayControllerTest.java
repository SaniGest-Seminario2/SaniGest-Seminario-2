package com.sanigest.gateway.controllers.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.Message;
import com.sanigest.contract.catalog.v1.AssignPriceListRequest;
import com.sanigest.contract.catalog.v1.AssignPriceListResponse;
import com.sanigest.contract.catalog.v1.CreatePriceListRequest;
import com.sanigest.contract.catalog.v1.GetPriceListRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsResponse;
import com.sanigest.contract.catalog.v1.ImportedPrice;
import com.sanigest.contract.catalog.v1.ListPriceListsRequest;
import com.sanigest.contract.catalog.v1.ListPriceListsResponse;
import com.sanigest.contract.catalog.v1.PriceListInput;
import com.sanigest.contract.catalog.v1.PriceListItem;
import com.sanigest.contract.catalog.v1.PriceListResponse;
import com.sanigest.contract.catalog.v1.PriceListServiceGrpc;
import com.sanigest.contract.catalog.v1.PriceListSummary;
import com.sanigest.contract.catalog.v1.UpdatePriceListRequest;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.catalog.PriceListServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The price lists against a simulated gRPC Catalog Service. */
class PriceListGatewayControllerTest {

    private static final String LIST_ID = "7c0f3f0e-9e57-4a39-8d4e-3a7f6a1f2b10";
    private static final String PRODUCT_ID = "7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10";
    private static final String CATEGORY_ID = "2d5b7f4c-6a0e-4f0e-9a53-1f7e1b7c9d21";
    private static final String CUSTOMER_ID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String COLLECTION = "/companies/10/price-lists";
    private static final PriceListInput WHOLESALE = PriceListInput.newBuilder().setName("Mayoristas").setActive(true)
        .setValidFrom("2026-12-01").addCustomerCategories("WHOLESALE")
        .addItems(PriceListItem.newBuilder().setProductId(PRODUCT_ID).setPercent("-10").setMinQuantity("10"))
        .addItems(PriceListItem.newBuilder().setCategoryId(CATEGORY_ID).setFixedPrice("500.00")).build();

    private final List<Message> received = Collections.synchronizedList(new ArrayList<>());
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new PriceListGatewayController(
                new PriceListServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String uri, Map<String, Object> body) {
        var request = webClient.method(method).uri(uri).header("Authorization", "Bearer test-token");
        return body == null ? request.exchange() : request.contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private static Map<String, Object> wholesale() {
        return new HashMap<>(Map.of("name", "Mayoristas", "active", true, "validFrom", "2026-12-01",
            "customerCategories", List.of("WHOLESALE"), "items", List.of(
                Map.of("productId", PRODUCT_ID, "percent", "-10", "minQuantity", "10"),
                Map.of("categoryId", CATEGORY_ID, "fixedPrice", "500.00"))));
    }

    @Test
    void everyOperationRequiresAuthorization() {
        webClient.get().uri(COLLECTION).exchange().expectStatus().isUnauthorized();
        webClient.get().uri(COLLECTION + "/" + LIST_ID).exchange().expectStatus().isUnauthorized();
        webClient.post().uri(COLLECTION).exchange().expectStatus().isUnauthorized();
        webClient.put().uri(COLLECTION + "/" + LIST_ID).exchange().expectStatus().isUnauthorized();
        webClient.put().uri("/companies/10/customers/" + CUSTOMER_ID + "/price-list").exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void listsAllOfThemOrTheOneOfACustomer() {
        send(HttpMethod.GET, COLLECTION, null).expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].name").isEqualTo("Mayoristas")
            .jsonPath("$.data[0].customerCategories[0]").isEqualTo("WHOLESALE")
            .jsonPath("$.data[0].validTo").isEqualTo(null)
            .jsonPath("$.data[0].itemCount").isEqualTo(2);
        send(HttpMethod.GET, COLLECTION + "?customerId=" + CUSTOMER_ID, null).expectStatus().isOk();
        send(HttpMethod.GET, COLLECTION + "?customerId=x", null).expectStatus().isBadRequest();
        assertEquals(List.of(ListPriceListsRequest.newBuilder().setCompanyId(10).build(),
            ListPriceListsRequest.newBuilder().setCompanyId(10).setCustomerId(CUSTOMER_ID).build()), received);
    }

    @Test
    void createsReadsAndReplacesAList() {
        send(HttpMethod.POST, COLLECTION, wholesale()).expectStatus().isCreated().expectBody()
            .jsonPath("$.data.items[0].percent").isEqualTo("-10")
            .jsonPath("$.data.items[0].fixedPrice").isEqualTo(null)
            .jsonPath("$.data.items[1].categoryId").isEqualTo(CATEGORY_ID)
            .jsonPath("$.data.items[1].minQuantity").isEqualTo(null);
        send(HttpMethod.GET, COLLECTION + "/" + LIST_ID, null).expectStatus().isOk();
        var body = wholesale();
        body.put("version", 3);
        send(HttpMethod.PUT, COLLECTION + "/" + LIST_ID, body).expectStatus().isOk();
        assertEquals(List.of(CreatePriceListRequest.newBuilder().setCompanyId(10).setValues(WHOLESALE).build(),
            GetPriceListRequest.newBuilder().setCompanyId(10).setPriceListId(LIST_ID).build(),
            UpdatePriceListRequest.newBuilder().setCompanyId(10).setPriceListId(LIST_ID).setVersion(3).setValues(WHOLESALE).build()),
            received);
    }

    @Test
    void assignsAListToACustomerOrTakesItAway() {
        String uri = "/companies/10/customers/" + CUSTOMER_ID + "/price-list";
        send(HttpMethod.PUT, uri, Map.of("priceListId", LIST_ID)).expectStatus().isOk();
        send(HttpMethod.PUT, uri, Collections.singletonMap("priceListId", null)).expectStatus().isOk();
        var request = AssignPriceListRequest.newBuilder().setCompanyId(10).setCustomerId(CUSTOMER_ID);
        assertEquals(List.of(request.clone().setPriceListId(LIST_ID).build(), request.build()), received);
    }

    @Test
    void importsPricesOrOnlyChecksThem() {
        String uri = COLLECTION + "/" + LIST_ID + "/import";
        send(HttpMethod.POST, uri, Map.of("validateOnly", true, "rows", List.of(Map.of("sku", "PAP-1", "percent", "-10"),
            Map.of("categoryId", CATEGORY_ID, "fixedPrice", "500.00", "minQuantity", "5")))).expectStatus().isOk().expectBody()
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows[0]").isEqualTo(1);
        assertEquals(List.of(ImportPriceListItemsRequest.newBuilder().setCompanyId(10).setPriceListId(LIST_ID).setValidateOnly(true)
            .addRows(ImportedPrice.newBuilder().setSku("PAP-1").setPercent("-10"))
            .addRows(ImportedPrice.newBuilder().setCategoryId(CATEGORY_ID).setFixedPrice("500.00").setMinQuantity("5")).build()), received);
        send(HttpMethod.POST, uri, Map.of("rows", List.of(Map.of("productId", PRODUCT_ID)))).expectStatus().isBadRequest();
        send(HttpMethod.POST, uri, Map.of("rows", List.of())).expectStatus().isBadRequest();
        webClient.post().uri(uri).exchange().expectStatus().isUnauthorized();
        assertEquals(1, received.size());
    }

    @Test
    void rejectsInvalidShapeWithoutCallingTheService() {
        send(HttpMethod.POST, COLLECTION, Map.of("version", 1, "items", List.of(Map.of("productId", "x", "price", "1"))))
            .expectStatus().isBadRequest().expectBody().jsonPath("$.data").value(problems -> {
                String text = String.valueOf(problems);
                for (String problem : List.of("version: Field not allowed", "name: Required", "active: Required",
                        "items[0].price: Field not allowed", "items[0].productId: ")) assertTrue(text.contains(problem), text);
            });
        assertTrue(received.isEmpty());
    }

    private final class Backend extends PriceListServiceGrpc.PriceListServiceImplBase {

        private <T> void reply(Message request, T response, StreamObserver<T> observer) {
            received.add(request);
            observer.onNext(response);
            observer.onCompleted();
        }

        private PriceListResponse list() {
            return PriceListResponse.newBuilder().setId(LIST_ID).setCompanyId(10).setValues(WHOLESALE).build();
        }

        @Override
        public void listPriceLists(ListPriceListsRequest request, StreamObserver<ListPriceListsResponse> observer) {
            reply(request, ListPriceListsResponse.newBuilder().addPriceLists(PriceListSummary.newBuilder().setId(LIST_ID)
                .setName("Mayoristas").setActive(true).addCustomerCategories("WHOLESALE").setItemCount(2)).build(), observer);
        }

        @Override
        public void getPriceList(GetPriceListRequest request, StreamObserver<PriceListResponse> observer) {
            reply(request, list(), observer);
        }

        @Override
        public void createPriceList(CreatePriceListRequest request, StreamObserver<PriceListResponse> observer) {
            reply(request, list(), observer);
        }

        @Override
        public void updatePriceList(UpdatePriceListRequest request, StreamObserver<PriceListResponse> observer) {
            reply(request, list(), observer);
        }

        @Override
        public void importPriceListItems(ImportPriceListItemsRequest request, StreamObserver<ImportPriceListItemsResponse> observer) {
            reply(request, ImportPriceListItemsResponse.newBuilder().setNewCount(1).addExistingRows(1).build(), observer);
        }

        @Override
        public void assignPriceList(AssignPriceListRequest request, StreamObserver<AssignPriceListResponse> observer) {
            reply(request, AssignPriceListResponse.getDefaultInstance(), observer);
        }
    }
}
