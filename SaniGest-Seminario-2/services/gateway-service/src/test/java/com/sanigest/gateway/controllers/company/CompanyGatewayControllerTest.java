package com.sanigest.gateway.controllers.company;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.*;
import com.sanigest.grpc.company.CompanyServiceClient;
import io.grpc.*;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class CompanyGatewayControllerTest {
    @Test void forwardsRequestAndMapsResponses() throws Exception {
        var auth = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
        ServerInterceptor checkAuth = new ServerInterceptor() {
            @Override public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                if (!"Bearer test-token".equals(headers.get(auth))) { call.close(Status.UNAUTHENTICATED, new Metadata()); return new ServerCall.Listener<>() {}; }
                return next.startCall(call, headers);
            }
        };
        var backend = new CompanyServiceGrpc.CompanyServiceImplBase() {
            @Override public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
                if (request.getName().isBlank()) { observer.onError(Status.INVALID_ARGUMENT.withDescription("name required").asRuntimeException()); return; }
                if (request.getName().equals("Modules")) assertEquals(Map.of("POS", false), request.getModulesMap());
                observer.onNext(CompanyResponse.newBuilder().setId(42).setName(request.getName()).setOwnerId("user-1").setCountry(request.getCountry())
                    .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("COMERCIO").build()); observer.onCompleted();
            }
        };
        try (var server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(backend, checkAuth))) {
            server.start();
            try (var client = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
            var webClient = WebTestClient.bindToController(new CompanyGatewayController(new CompanyServiceClient(client,
                Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
            webClient.post().uri("/companies").bodyValue(Map.of("name", "Acme")).exchange().expectStatus()
                .isUnauthorized();
            webClient.post().uri("/companies").header("Authorization", "Bearer wrong").bodyValue(Map.of("name", "Acme"))
                .exchange().expectStatus().isUnauthorized();
            webClient.post().uri("/companies").header("Authorization", "Bearer test-token")
                .bodyValue(Map.of("name", "")).exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.data")
                .isEqualTo("name required");
            webClient.post().uri("/companies").header("Authorization", "Bearer test-token")
                .bodyValue(Map.of("name", "Acme", "country", "DO")).exchange().expectStatus().isCreated().expectBody()
                .jsonPath("$.success").isEqualTo(true).jsonPath("$.data.id").isEqualTo(42).jsonPath("$.data.name").isEqualTo("Acme").jsonPath("$.data.ownerId").isEqualTo("user-1")
                .jsonPath("$.data.country").isEqualTo("DO");
            // A module without a value keeps its default.
            webClient.post().uri("/companies").header("Authorization", "Bearer test-token")
                .header("Content-Type", "application/json")
                .bodyValue("{\"name\": \"Modules\", \"modules\": {\"POS\": false, \"ASSISTANT\": null}}")
                .exchange().expectStatus().isCreated();
            }
        }
    }
}
