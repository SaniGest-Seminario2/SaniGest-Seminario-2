package com.sanigest.gateway.controllers.company;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Message;
import com.sanigest.contract.company.v1.*;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class CompanyModuleGatewayControllerTest {

    private static final String BASE = "/companies/10/modules";

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new CompanyModuleGatewayController(
            new CompanyServiceClient(channel, Duration.ofSeconds(5)))).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void listsTheModulesOfTheCompany() {
        webClient.get().uri(BASE).header("Authorization", "Bearer t").exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.data[0].module").isEqualTo("SALES")
            .jsonPath("$.data[0].enabled").isEqualTo(true)
            .jsonPath("$.data[0].locked").isEqualTo(true)
            .jsonPath("$.data[1].module").isEqualTo("BUDGETS")
            .jsonPath("$.data[1].enabled").isEqualTo(false)
            .jsonPath("$.data[1].plan").isEqualTo("PRO")
            .jsonPath("$.data[1].requirements[0]").isEqualTo("ACCOUNTING");
        assertEquals(ListCompanyModulesRequest.newBuilder().setCompanyId(10).build(), received.getFirst());
    }

    @Test
    void switchesAModuleAndForwardsTheRejection() {
        put("/POS", Map.of("enabled", false)).expectStatus().isOk().expectBody().jsonPath("$.data.length()").isEqualTo(2);
        assertEquals(UpdateCompanyModuleRequest.newBuilder().setCompanyId(10).setModule("POS").build(), received.getFirst());
        put("/SALES", Map.of("enabled", false)).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("module: This module is always on");
    }

    @Test
    void rejectsBadShapesAndMissingCredentialsWithoutCallingTheService() {
        put("/POS", Map.of()).expectStatus().isBadRequest();
        put("/POS", Map.of("enabled", "no")).expectStatus().isBadRequest();
        put("/POS", Map.of("enabled", true, "plan", "PRO")).expectStatus().isBadRequest();
        webClient.get().uri("/companies/0/modules").header("Authorization", "Bearer t").exchange().expectStatus().isBadRequest();
        webClient.get().uri(BASE).exchange().expectStatus().isUnauthorized();
        webClient.put().uri(BASE + "/POS").bodyValue(Map.of("enabled", true)).exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec put(String path, Object body) {
        return webClient.put().uri(BASE + path).header("Authorization", "Bearer t").bodyValue(body).exchange();
    }

    private final class Backend extends CompanyServiceGrpc.CompanyServiceImplBase {
        private final CompanyModulesResponse modules = CompanyModulesResponse.newBuilder().setCompanyId(10)
            .addModules(CompanyModuleState.newBuilder().setModule("SALES").setEnabled(true).setLocked(true).setPlan("BASIC"))
            .addModules(CompanyModuleState.newBuilder().setModule("BUDGETS").setPlan("PRO").addRequirements("ACCOUNTING"))
            .build();

        @Override
        public void listCompanyModules(ListCompanyModulesRequest request, StreamObserver<CompanyModulesResponse> observer) {
            received.add(request);
            observer.onNext(modules);
            observer.onCompleted();
        }

        @Override
        public void updateCompanyModule(UpdateCompanyModuleRequest request, StreamObserver<CompanyModulesResponse> observer) {
            received.add(request);
            if (request.getModule().equals("SALES")) {
                observer.onError(Status.INVALID_ARGUMENT.withDescription("module: moduleAlwaysOn").asRuntimeException());
                return;
            }
            observer.onNext(modules);
            observer.onCompleted();
        }
    }
}
