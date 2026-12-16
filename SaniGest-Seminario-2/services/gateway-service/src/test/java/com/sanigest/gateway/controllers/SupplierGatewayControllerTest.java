package com.sanigest.gateway.controllers;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.*;
import com.sanigest.gateway.config.CorrelationIdWebFilter;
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
 * {@code POST /companies/{companyId}/suppliers} contra un Purchasing Service gRPC simulado: forma de la solicitud,
 * valores por defecto, reenvío del header Authorization, mapeo de la respuesta y de los errores.
 */
class SupplierGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String SUPPLIER_ID = "2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";
    private static final String USER = "16e6b328-d953-4ebc-a277-c301a0ac182d";

    private final List<CreateSupplierRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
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
            .webFilter(new CorrelationIdWebFilter())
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

    private WebTestClient.ResponseSpec post(String uri, Map<String, Object> body) {
        return web.post().uri(uri).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    private final class Backend extends SupplierServiceGrpc.SupplierServiceImplBase {
        @Override
        public void createSupplier(CreateSupplierRequest request, StreamObserver<SupplierResponse> observer) {
            received.add(request);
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
                .setStatus(SupplierStatus.SUPPLIER_STATUS_ACTIVE).setCreatedBy(USER)
                .setCreatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .build());
            observer.onCompleted();
        }
    }
}
