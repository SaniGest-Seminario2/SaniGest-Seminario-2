package com.sanigest.gateway.controllers;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.*;
import com.sanigest.gateway.config.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.purchasing.SupplierServiceClient;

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
 * {@code POST} and {@code GET /companies/{companyId}/suppliers}, and {@code GET} and {@code PUT} by id, against a simulated gRPC Purchasing
 * Service: form of the request, default values, forwarding of the Authorization header, mapping of the response and of the errors.
 */
class SupplierGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String SUPPLIER_ID = "2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";
    private static final String DETAIL = "/companies/10/suppliers/" + SUPPLIER_ID;
    private static final String USER = "16e6b328-d953-4ebc-a277-c301a0ac182d";

    private final List<CreateSupplierRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final List<ListSuppliersRequest> listed = Collections.synchronizedList(new ArrayList<>());
    private final List<GetSupplierRequest> read = Collections.synchronizedList(new ArrayList<>());
    private final List<UpdateSupplierRequest> updated = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<ImportSuppliersRequest> imported = new AtomicReference<>();
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient web;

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
        var client = new SupplierServiceClient(channel, Duration.ofSeconds(5));
        web = WebTestClient.bindToController(new SupplierGatewayController(client))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void requiresAuthorizationBeforeReadingTheBody() {
        web.post().uri("/companies/10/suppliers").contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json")
            .exchange()
            .expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.message").isEqualTo("Se requiere autenticación");
        assertTrue(received.isEmpty());
    }

    @Test
    void createsSupplierForwardingAuthorizationAndApplyingDefaults() {
        post("/companies/10/suppliers", Map.of("name", "  Distribuidora Sol  ", "taxId", "4-01-00755-1",
                "email", "compras@sol.do"))
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Proveedor registrado correctamente")
            .jsonPath("$.data.id").isEqualTo(SUPPLIER_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.name").isEqualTo("Distribuidora Sol")
            .jsonPath("$.data.supplyType").isEqualTo("BOTH")
            .jsonPath("$.data.category").doesNotExist()
            .jsonPath("$.data.paymentTerm").isEqualTo("CASH")
            .jsonPath("$.data.creditTermDays").doesNotExist()
            .jsonPath("$.data.status").isEqualTo("ACTIVE")
            .jsonPath("$.data.phone").doesNotExist()
            .jsonPath("$.data.createdAt").isEqualTo("2026-12-14T14:00:00Z");

        assertEquals(List.of(TOKEN), receivedAuthorization);
        var request = received.get(0);
        assertEquals(10, request.getCompanyId());
        assertEquals("Distribuidora Sol", request.getName());
        assertEquals(SupplyType.SUPPLY_TYPE_UNSPECIFIED, request.getSupplyType());
        assertEquals(SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED, request.getCategory());
        assertEquals(0, request.getCreditTermDays());
    }

    @Test
    void mapsEveryDropdownValueAndTheCreditTerm() {
        post("/companies/10/suppliers", Map.of("name", "Sol", "supplyType", "SERVICES",
                "category", "PROFESSIONAL_SERVICES", "paymentTerm", "CREDIT", "creditTermDays", 60,
                "status", "INACTIVE"))
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.data.category").isEqualTo("PROFESSIONAL_SERVICES")
            .jsonPath("$.data.creditTermDays").isEqualTo(60);
        var request = received.get(0);
        assertEquals(SupplyType.SUPPLY_TYPE_SERVICES, request.getSupplyType());
        assertEquals(SupplierCategory.SUPPLIER_CATEGORY_PROFESSIONAL_SERVICES, request.getCategory());
        assertEquals(SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_CREDIT, request.getPaymentTerm());
        assertEquals(60, request.getCreditTermDays());
        assertEquals(SupplierStatus.SUPPLIER_STATUS_INACTIVE, request.getStatus());
    }

    @Test
    void rejectsInvalidShapeWithoutCallingTheService() {
        var body = new HashMap<String, Object>();
        body.put("supplyType", "OTRO");
        body.put("paymentTerm", "UNSPECIFIED");
        body.put("creditTermDays", "30");
        body.put("email", 5);
        body.put("createdBy", USER);
        post("/companies/abc/suppliers", body)
            .expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Error de validación")
            .jsonPath("$.data").isEqualTo("companyId: Debe ser un identificador positivo; name: Es obligatorio; "
                + "email: Debe ser texto; supplyType: Valor no permitido. Valores: PRODUCTS, SERVICES, BOTH; "
                + "paymentTerm: Valor no permitido. Valores: CASH, CREDIT, BOTH; "
                + "creditTermDays: Debe ser un número entero; createdBy: campo no permitido");
        assertTrue(received.isEmpty());

        post("/companies/10/suppliers", Map.of("name", "Sol", "creditTermDays", 30.5))
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("creditTermDays: Debe ser un número entero");
        assertTrue(received.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.ALREADY_EXISTS.withDescription("Ya existe un proveedor con ese documento en la empresa"));
        post("/companies/10/suppliers", Map.of("name", "Sol")).expectStatus().isEqualTo(409);

        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permisos"));
        post("/companies/10/suppliers", Map.of("name", "Sol")).expectStatus().isForbidden();

        failWith.set(Status.INVALID_ARGUMENT.withDescription(
            "creditTermDays: Es obligatorio cuando la condición de pago es a crédito"));
        post("/companies/10/suppliers", Map.of("name", "Sol", "paymentTerm", "BOTH"))
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data")
            .isEqualTo("creditTermDays: Es obligatorio cuando la condición de pago es a crédito");
    }

    @Test
    void listsSuppliersForwardingFiltersAndAuthorization() {
        web.get().uri("/companies/10/suppliers?page=1&size=5&q={q}&status=INACTIVE&sort=createdAt,desc", " sol ")
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Proveedores obtenidos")
            .jsonPath("$.data.items[0].id").isEqualTo(SUPPLIER_ID)
            .jsonPath("$.data.items[0].name").isEqualTo("Distribuidora Sol")
            .jsonPath("$.data.items[0].taxId").isEqualTo("401007551")
            .jsonPath("$.data.items[0].contactName").doesNotExist()
            .jsonPath("$.data.items[0].category").doesNotExist()
            .jsonPath("$.data.items[0].paymentTerm").isEqualTo("CREDIT")
            .jsonPath("$.data.items[0].status").isEqualTo("INACTIVE")
            .jsonPath("$.data.items[0].outstandingBalance").isEqualTo("112.40")
            .jsonPath("$.data.page").isEqualTo(1)
            .jsonPath("$.data.size").isEqualTo(5)
            .jsonPath("$.data.totalElements").isEqualTo(6)
            .jsonPath("$.data.totalPages").isEqualTo(2);

        assertEquals(List.of(TOKEN), receivedAuthorization);
        var request = listed.get(0);
        assertEquals(10, request.getCompanyId());
        assertEquals(1, request.getPage());
        assertEquals(5, request.getSize());
        assertEquals("sol", request.getQuery());
        assertEquals(SupplierStatus.SUPPLIER_STATUS_INACTIVE, request.getStatus());
        assertEquals(SupplierSort.SUPPLIER_SORT_CREATED_AT_DESC, request.getSort());
    }

    @Test
    void listDefaultsLeaveTheDecisionToTheService() {
        web.get().uri("/companies/10/suppliers").header("Authorization", TOKEN).exchange().expectStatus().isOk();
        var request = listed.get(0);
        assertEquals(0, request.getPage());
        assertEquals(0, request.getSize());
        assertEquals("", request.getQuery());
        assertEquals(SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED, request.getStatus());
        assertEquals(SupplierSort.SUPPLIER_SORT_UNSPECIFIED, request.getSort());
    }

    @Test
    void listRejectsInvalidParamsAndMissingAuthorization() {
        web.get().uri("/companies/10/suppliers").exchange().expectStatus().isUnauthorized();
        web.get().uri("/companies/10/suppliers?page=-1&size=500&status=active&sort=name,desc&q=" + "a".repeat(101))
            .header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("q: No debe superar 100 caracteres; "
                + "page: Debe ser un entero entre 0 y 10000; size: Debe ser un entero entre 1 y 100; "
                + "status: Valor no permitido. Valores: ACTIVE, INACTIVE; "
                + "sort: Valor no permitido. Valores: name,asc, createdAt,desc");
        assertTrue(listed.isEmpty());

        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permisos"));
        web.get().uri("/companies/10/suppliers").header("Authorization", TOKEN).exchange().expectStatus().isForbidden();
    }

    @Test
    void getsTheDetailWithTheVersionAtTheSameLevel() {
        web.get().uri(DETAIL).header("Authorization", TOKEN).exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Proveedor obtenido")
            .jsonPath("$.data.id").isEqualTo(SUPPLIER_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.name").isEqualTo("Distribuidora Sol")
            .jsonPath("$.data.version").isEqualTo(7)
            .jsonPath("$.data.supplier").doesNotExist()
            .jsonPath("$.data.outstandingBalance").isEqualTo(null);
        assertEquals(List.of(TOKEN), receivedAuthorization);
        assertEquals(10, read.get(0).getCompanyId());
        assertEquals(SUPPLIER_ID, read.get(0).getSupplierId());
    }

    @Test
    void detailMapsAuthenticationShapeAndServiceErrors() {
        web.get().uri(DETAIL).exchange().expectStatus().isUnauthorized();
        web.get().uri("/companies/0/suppliers/" + SUPPLIER_ID).header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(read.isEmpty());

        failWith.set(Status.NOT_FOUND.withDescription("El proveedor no existe en la empresa"));
        web.get().uri("/companies/10/suppliers/abc").header("Authorization", TOKEN).exchange()
            .expectStatus().isNotFound();
        failWith.set(Status.PERMISSION_DENIED);
        web.get().uri(DETAIL).header("Authorization", TOKEN).exchange().expectStatus().isForbidden();
    }

    @Test
    void updatesForwardingTheVersionAndEveryField() {
        put(Map.of("version", 6, "name", " Distribuidora Sol ", "supplyType", "PRODUCTS", "paymentTerm", "CREDIT",
                "creditTermDays", 30, "status", "INACTIVE"))
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Proveedor actualizado correctamente")
            .jsonPath("$.data.version").isEqualTo(7)
            .jsonPath("$.data.creditTermDays").isEqualTo(30);

        assertEquals(List.of(TOKEN), receivedAuthorization);
        var request = updated.get(0);
        assertEquals(SUPPLIER_ID, request.getSupplierId());
        assertEquals(6, request.getVersion());
        assertEquals(10, request.getSupplier().getCompanyId());
        assertEquals("Distribuidora Sol", request.getSupplier().getName());
        assertEquals(SupplyType.SUPPLY_TYPE_PRODUCTS, request.getSupplier().getSupplyType());
        assertEquals(SupplierStatus.SUPPLIER_STATUS_INACTIVE, request.getSupplier().getStatus());
        assertEquals("", request.getSupplier().getPhone());
    }

    @Test
    void updateRejectsInvalidShapeWithoutCallingTheService() {
        web.put().uri(DETAIL).contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json").exchange()
            .expectStatus().isUnauthorized();
        put(Map.of("createdBy", USER)).expectStatus().isBadRequest().expectBody().jsonPath("$.data")
            .isEqualTo("name: Es obligatorio; version: Es obligatorio; createdBy: campo no permitido");
        for (Object version : List.of("1", 1.5, true)) {
            put(Map.of("name", "Sol", "version", version)).expectStatus().isBadRequest().expectBody()
                .jsonPath("$.data").isEqualTo("version: Debe ser un número entero");
        }
        assertTrue(updated.isEmpty());
        // The version only exists when editing.
        post("/companies/10/suppliers", Map.of("name", "Sol", "version", 1)).expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("version: campo no permitido");
    }

    @Test
    void updateMapsServiceErrors() {
        var body = Map.<String, Object>of("name", "Sol", "version", 0);
        failWith.set(Status.ALREADY_EXISTS);
        put(body).expectStatus().isEqualTo(409);
        failWith.set(Status.NOT_FOUND);
        put(body).expectStatus().isNotFound();
        failWith.set(Status.PERMISSION_DENIED);
        put(body).expectStatus().isForbidden();
        failWith.set(Status.UNAVAILABLE);
        put(body).expectStatus().isEqualTo(503);
        assertEquals(4, updated.size(), "a write is never retried");
    }

    @Test
    void importsRowsForwardingTheCompanyAndTheMode() {
        var rows = List.of(Map.of("name", "Sol"), Map.of("name", "Luna", "paymentTerm", "CREDIT", "creditTermDays", 30));
        post("/companies/10/suppliers/import", Map.of("rows", rows, "validateOnly", true))
            .expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Archivo comprobado")
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows[0]").isEqualTo(1);
        assertTrue(imported.get().getValidateOnly());
        assertEquals(10, imported.get().getCompanyId());
        assertEquals(30, imported.get().getRows(1).getCreditTermDays());

        post("/companies/10/suppliers/import", Map.of("rows", rows)).expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Importación completada");
        assertFalse(imported.get().getValidateOnly());
    }

    @Test
    void reportsImportProblemsWithTheRowPosition() {
        post("/companies/10/suppliers/import", Map.of("rows", List.of(Map.of("name", "Sol"), Map.of("id", "x"))))
            .expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo(
                "rows[1].name: Es obligatorio; rows[1].id: campo no permitido");
        post("/companies/10/suppliers/import", Map.of("rows", List.of())).expectStatus().isBadRequest();
        post("/companies/10/suppliers/import", Map.of("rows", Collections.nCopies(101, Map.of())))
            .expectStatus().isBadRequest();
        web.post().uri("/companies/10/suppliers/import").exchange().expectStatus().isUnauthorized();
        assertNull(imported.get());
    }

    private WebTestClient.ResponseSpec put(Map<String, Object> body) {
        return web.put().uri(DETAIL).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec post(String uri, Map<String, Object> body) {
        return web.post().uri(uri).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    private final class Backend extends SupplierServiceGrpc.SupplierServiceImplBase {
        @Override
        public void importSuppliers(ImportSuppliersRequest request, StreamObserver<ImportSuppliersResponse> observer) {
            imported.set(request);
            observer.onNext(ImportSuppliersResponse.newBuilder().setNewCount(1).addExistingRows(1).build());
            observer.onCompleted();
        }

        @Override
        public void getSupplier(GetSupplierRequest request, StreamObserver<SupplierResponse> observer) {
            read.add(request);
            respond(CreateSupplierRequest.newBuilder().setCompanyId(request.getCompanyId())
                .setName("Distribuidora Sol").build(), 7, observer);
        }

        @Override
        public void updateSupplier(UpdateSupplierRequest request, StreamObserver<SupplierResponse> observer) {
            updated.add(request);
            respond(request.getSupplier(), request.getVersion() + 1, observer);
        }

        @Override
        public void listSuppliers(ListSuppliersRequest request, StreamObserver<ListSuppliersResponse> observer) {
            listed.add(request);
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            observer.onNext(ListSuppliersResponse.newBuilder()
                .addSuppliers(SupplierSummary.newBuilder().setId(SUPPLIER_ID).setName("Distribuidora Sol")
                    .setOutstandingBalance("112.40")
                    .setTaxId("401007551").setPaymentTerm(SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_CREDIT)
                    .setStatus(SupplierStatus.SUPPLIER_STATUS_INACTIVE))
                .setPage(PageInfo.newBuilder().setPage(request.getPage()).setSize(request.getSize() == 0 ? 20
                    : request.getSize()).setTotalElements(6).setTotalPages(2))
                .build());
            observer.onCompleted();
        }

        @Override
        public void createSupplier(CreateSupplierRequest request, StreamObserver<SupplierResponse> observer) {
            received.add(request);
            respond(request, 0, observer);
        }

        private void respond(CreateSupplierRequest request, long version, StreamObserver<SupplierResponse> observer) {
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            var term = request.getPaymentTerm() == SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_UNSPECIFIED
                ? SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_CASH : request.getPaymentTerm();
            var type = request.getSupplyType() == SupplyType.SUPPLY_TYPE_UNSPECIFIED
                ? SupplyType.SUPPLY_TYPE_BOTH : request.getSupplyType();
            observer.onNext(SupplierResponse.newBuilder()
                .setId(SUPPLIER_ID).setCompanyId(request.getCompanyId()).setName(request.getName())
                .setTaxId("401007551").setEmail(request.getEmail()).setSupplyType(type)
                .setCategory(request.getCategory()).setPaymentTerm(term)
                .setCreditTermDays(request.getCreditTermDays())
                .setStatus(SupplierStatus.SUPPLIER_STATUS_ACTIVE).setCreatedBy(USER).setVersion(version)
                .setCreatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .build());
            observer.onCompleted();
        }
    }
}
