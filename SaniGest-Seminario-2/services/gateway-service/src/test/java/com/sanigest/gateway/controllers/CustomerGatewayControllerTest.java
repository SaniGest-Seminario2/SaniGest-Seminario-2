package com.sanigest.gateway.controllers;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.customer.v1.*;
import com.sanigest.gateway.config.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.customer.CustomerServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * {@code POST /companies/{companyId}/customers} against a simulated gRPC Customer Service: form of the request,
 * default values, forwarding of the Authorization header, mapping of the response and of the errors.
 */
class CustomerGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String CUSTOMER_ID = "2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";
    private static final String USER = "16e6b328-d953-4ebc-a277-c301a0ac182d";

    private final List<CreateCustomerRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<UpdateCustomerRequest> updated = new AtomicReference<>();
    private final AtomicReference<ImportCustomersRequest> imported = new AtomicReference<>();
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
        var client = new CustomerServiceClient(channel, Duration.ofSeconds(5));
        web = WebTestClient.bindToController(new CustomerGatewayController(client))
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
        web.post().uri("/companies/10/customers").contentType(MediaType.APPLICATION_JSON).bodyValue("no-es-json")
            .exchange()
            .expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.message").isEqualTo("Se requiere autenticación");
        assertTrue(received.isEmpty());
    }

    @Test
    void createsCustomerForwardingAuthorizationAndApplyingDefaults() {
        post("/companies/10/customers", Map.of("customerType", "INDIVIDUAL", "fullName", "  Juan Pérez  ",
                "taxId", "001-1391820-5", "email", "juan@example.com"))
            .expectStatus().isCreated()
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Cliente registrado correctamente")
            .jsonPath("$.data.id").isEqualTo(CUSTOMER_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.customerType").isEqualTo("INDIVIDUAL")
            .jsonPath("$.data.fiscalReceiptType").isEqualTo("FINAL_CONSUMER")
            .jsonPath("$.data.paymentTerm").isEqualTo("CASH")
            .jsonPath("$.data.category").isEqualTo("REGULAR")
            .jsonPath("$.data.status").isEqualTo("ACTIVE")
            .jsonPath("$.data.secondaryPhone").doesNotExist()
            .jsonPath("$.data.createdAt").isEqualTo("2026-12-14T14:00:00Z");

        assertEquals(List.of(TOKEN), receivedAuthorization);
        var request = received.get(0);
        assertEquals(10, request.getCompanyId());
        assertEquals(CustomerType.CUSTOMER_TYPE_INDIVIDUAL, request.getCustomerType());
        assertEquals("Juan Pérez", request.getFullName());
        assertEquals(FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED, request.getFiscalReceiptType());
        assertEquals(CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED, request.getStatus());
        assertEquals("", request.getCountry());
    }

    @Test
    void mapsEveryDropdownValue() {
        post("/companies/10/customers", Map.of("customerType", "LEGAL_ENTITY", "fullName", "Distribuidora SRL",
                "fiscalReceiptType", "TAX_CREDIT", "paymentTerm", "BOTH", "category", "WHOLESALE",
                "status", "INACTIVE"))
            .expectStatus().isCreated();
        var request = received.get(0);
        assertEquals(CustomerType.CUSTOMER_TYPE_LEGAL_ENTITY, request.getCustomerType());
        assertEquals(FiscalReceiptType.FISCAL_RECEIPT_TYPE_TAX_CREDIT, request.getFiscalReceiptType());
        assertEquals(PaymentTerm.PAYMENT_TERM_BOTH, request.getPaymentTerm());
        assertEquals(CustomerCategory.CUSTOMER_CATEGORY_WHOLESALE, request.getCategory());
        assertEquals(CustomerStatus.CUSTOMER_STATUS_INACTIVE, request.getStatus());
    }

    @Test
    void rejectsInvalidShapeWithoutCallingTheService() {
        post("/companies/abc/customers", Map.of("customerType", "OTRO", "paymentTerm", "UNSPECIFIED",
                "email", 5, "createdBy", USER))
            .expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.message").isEqualTo("Error de validación")
            .jsonPath("$.data").isEqualTo("companyId: Debe ser un identificador positivo; "
                + "customerType: Valor no permitido. Valores: INDIVIDUAL, LEGAL_ENTITY; fullName: Es obligatorio; "
                + "email: Debe ser texto; paymentTerm: Valor no permitido. Valores: CASH, CREDIT, BOTH; "
                + "createdBy: campo no permitido");
        assertTrue(received.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.ALREADY_EXISTS.withDescription("Ya existe un cliente con ese documento en la empresa"));
        post("/companies/10/customers", Map.of("customerType", "INDIVIDUAL", "fullName", "Juan"))
            .expectStatus().isEqualTo(409);

        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene permisos"));
        post("/companies/10/customers", Map.of("customerType", "INDIVIDUAL", "fullName", "Juan"))
            .expectStatus().isForbidden();

        failWith.set(Status.INVALID_ARGUMENT.withDescription("taxId: Debe ser un RNC válido (9 dígitos)"));
        post("/companies/10/customers", Map.of("customerType", "LEGAL_ENTITY", "fullName", "X SRL"))
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("taxId: Debe ser un RNC válido (9 dígitos)");
    }

    @Test
    void updatesWithTheVersionReadAndRequiresIt() {
        var body = Map.<String, Object>of("customerType", "INDIVIDUAL", "fullName", "Juan Pérez", "version", 3);
        put(body).expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Cliente actualizado correctamente")
            .jsonPath("$.data.version").isEqualTo(4);
        var request = updated.get();
        assertEquals(CUSTOMER_ID, request.getCustomerId());
        assertEquals(3, request.getVersion());
        assertEquals(10, request.getCustomer().getCompanyId());

        put(Map.of("customerType", "INDIVIDUAL", "fullName", "Juan Pérez")).expectStatus().isBadRequest();
    }

    @Test
    void importsRowsForwardingTheCompanyAndTheMode() {
        var rows = List.of(Map.of("customerType", "INDIVIDUAL", "fullName", "Juan"),
            Map.of("customerType", "LEGAL_ENTITY", "fullName", "X SRL"));
        post("/companies/10/customers/import", Map.of("rows", rows, "validateOnly", true))
            .expectStatus().isOk().expectBody()
            .jsonPath("$.message").isEqualTo("Archivo comprobado")
            .jsonPath("$.data.newCount").isEqualTo(1)
            .jsonPath("$.data.existingRows[0]").isEqualTo(1);
        assertTrue(imported.get().getValidateOnly());
        assertEquals(10, imported.get().getCompanyId());
        assertEquals("X SRL", imported.get().getRows(1).getFullName());

        post("/companies/10/customers/import", Map.of("rows", rows)).expectStatus().isOk()
            .expectBody().jsonPath("$.message").isEqualTo("Importación completada");
        assertFalse(imported.get().getValidateOnly());
    }

    @Test
    void reportsImportProblemsWithTheRowPosition() {
        post("/companies/10/customers/import", Map.of("rows", List.of(
                Map.of("customerType", "INDIVIDUAL", "fullName", "Juan"), Map.of("customerType", "OTRO", "id", "x"), 5)))
            .expectStatus().isBadRequest().expectBody().jsonPath("$.data").isEqualTo(
                "rows[2]: Debe ser un objeto; rows[1].customerType: Valor no permitido. Valores: INDIVIDUAL, LEGAL_ENTITY; "
                + "rows[1].fullName: Es obligatorio; rows[1].id: campo no permitido");
        post("/companies/10/customers/import", Map.of("rows", List.of())).expectStatus().isBadRequest();
        post("/companies/10/customers/import", Map.of("rows", java.util.Collections.nCopies(101, Map.of())))
            .expectStatus().isBadRequest();
        web.post().uri("/companies/10/customers/import").exchange().expectStatus().isUnauthorized();
        assertNull(imported.get());
    }

    private WebTestClient.ResponseSpec put(Map<String, Object> body) {
        return web.put().uri("/companies/10/customers/" + CUSTOMER_ID).header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec post(String uri, Map<String, Object> body) {
        return web.post().uri(uri).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body).exchange();
    }

    private final class Backend extends CustomerServiceGrpc.CustomerServiceImplBase {
        @Override
        public void importCustomers(ImportCustomersRequest request, StreamObserver<ImportCustomersResponse> observer) {
            imported.set(request);
            observer.onNext(ImportCustomersResponse.newBuilder().setNewCount(1).addExistingRows(1).build());
            observer.onCompleted();
        }

        @Override
        public void updateCustomer(UpdateCustomerRequest request, StreamObserver<CustomerResponse> observer) {
            updated.set(request);
            observer.onNext(CustomerResponse.newBuilder().setCreatedAt(AT).setUpdatedAt(AT).setId(request.getCustomerId())
                .setCompanyId(request.getCustomer().getCompanyId()).setCustomerType(request.getCustomer().getCustomerType())
                .setFullName(request.getCustomer().getFullName()).setCountry("República Dominicana")
                .setFiscalReceiptType(FiscalReceiptType.FISCAL_RECEIPT_TYPE_FINAL_CONSUMER)
                .setPaymentTerm(PaymentTerm.PAYMENT_TERM_CASH).setCategory(CustomerCategory.CUSTOMER_CATEGORY_REGULAR)
                .setStatus(CustomerStatus.CUSTOMER_STATUS_ACTIVE).setCreatedBy(USER)
                .setVersion(request.getVersion() + 1).build());
            observer.onCompleted();
        }

        @Override
        public void createCustomer(CreateCustomerRequest request, StreamObserver<CustomerResponse> observer) {
            received.add(request);
            Status failure = failWith.get();
            if (failure != null) {
                observer.onError(failure.asRuntimeException());
                return;
            }
            var type = request.getFiscalReceiptType() == FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED
                ? FiscalReceiptType.FISCAL_RECEIPT_TYPE_FINAL_CONSUMER : request.getFiscalReceiptType();
            observer.onNext(CustomerResponse.newBuilder()
                .setId(CUSTOMER_ID).setCompanyId(request.getCompanyId()).setCustomerType(request.getCustomerType())
                .setFullName(request.getFullName()).setTaxId("00113918205").setEmail(request.getEmail())
                .setCountry("República Dominicana").setFiscalReceiptType(type)
                .setPaymentTerm(PaymentTerm.PAYMENT_TERM_CASH).setCategory(CustomerCategory.CUSTOMER_CATEGORY_REGULAR)
                .setStatus(CustomerStatus.CUSTOMER_STATUS_ACTIVE).setCreatedBy(USER)
                .setCreatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .build());
            observer.onCompleted();
        }
    }
}
