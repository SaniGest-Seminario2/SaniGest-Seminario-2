package com.sanigest.gateway.controllers.assistant;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.assistant.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.assistant.AssistantServiceClient;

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

/** Assistant against a simulated gRPC Assistant Service: form of the request and the response, and errors. */
class AssistantGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Suggestion SUGGESTION = Suggestion.newBuilder().setLabel("Buscar una factura")
        .setPrompt("Busca la factura ").setComplete(false).build();

    private final List<AskRequest> asked = Collections.synchronizedList(new ArrayList<>());
    private final List<Long> companies = Collections.synchronizedList(new ArrayList<>());
    private final List<String> languages = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<AskResponse> answer = new AtomicReference<>();
    private final AtomicReference<Status> failWith = new AtomicReference<>();

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        answer.set(AskResponse.newBuilder().setAnswer("Vendieron RD$ 10").setOutcome(AnswerOutcome.ANSWER_OUTCOME_ANSWERED)
            .addLinks(AnswerLink.newBuilder().setLabel("Ver ventas").setPath("/sales")).build());
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Backend()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(
                new AssistantGatewayController(new AssistantServiceClient(channel, Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec ask(Object body) {
        return webClient.post().uri("/companies/10/assistant/ask").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    @Test
    void requiresAuthorization() {
        webClient.get().uri("/companies/10/assistant/capabilities").exchange().expectStatus().isUnauthorized();
        webClient.post().uri("/companies/10/assistant/ask").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("question", "hola")).exchange().expectStatus().isUnauthorized();
        assertTrue(asked.isEmpty());
        assertTrue(companies.isEmpty());
    }

    @Test
    void returnsTheTopicsOfTheRole() {
        webClient.get().uri("/companies/10/assistant/capabilities").header("Authorization", TOKEN).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.available").isEqualTo(true)
            .jsonPath("$.data.starters[0].label").isEqualTo("Buscar una factura")
            .jsonPath("$.data.starters[0].complete").isEqualTo(false)
            .jsonPath("$.data.topics[0].id").isEqualTo("invoices")
            .jsonPath("$.data.topics[0].suggestions[0].prompt").isEqualTo("Busca la factura ");
        assertEquals(List.of(10L), companies);
    }

    @Test
    void forwardsQuestionAndHistoryWithTheCompanyOfTheRoute() {
        ask(Map.of("question", " ¿y ayer? ", "history", List.of(
                Map.of("author", "USER", "text", "¿Cuánto vendimos hoy?"),
                Map.of("author", "ASSISTANT", "text", "RD$ 5"))))
            .expectStatus().isOk().expectBody()
            .jsonPath("$.data.answer").isEqualTo("Vendieron RD$ 10")
            .jsonPath("$.data.outcome").isEqualTo("ANSWERED")
            .jsonPath("$.data.links[0].path").isEqualTo("/sales")
            .jsonPath("$.data.suggestions.length()").isEqualTo(0);
        var request = asked.getFirst();
        assertEquals(10, request.getCompanyId());
        assertEquals("¿y ayer?", request.getQuestion());
        assertEquals(List.of(ChatAuthor.CHAT_AUTHOR_USER, ChatAuthor.CHAT_AUTHOR_ASSISTANT),
            request.getHistoryList().stream().map(ChatMessage::getAuthor).toList());
    }

    @Test
    void theLanguageIsOptionalAndOnlyTheSupportedOnesPass() {
        ask(Map.of("question", "hello", "language", "en-US")).expectStatus().isOk();
        ask(Map.of("question", "hola")).expectStatus().isOk();
        assertEquals(List.of("en-US", ""), asked.stream().map(AskRequest::getLanguage).toList());
        ask(Map.of("question", "hola", "language", "fr-FR")).expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("language: Value not allowed. Values: es-DO, en-US");
        for (String language : List.of("en-US", "fr-FR")) {
            webClient.get().uri("/companies/10/assistant/capabilities?language=" + language)
                .header("Authorization", TOKEN)
                .exchange().expectStatus().isEqualTo(language.equals("en-US") ? 200 : 400);
        }
        assertEquals(List.of("en-US"), languages);
    }

    @Test
    void everyOutcomeHasADomainName() {
        for (var outcome : List.of("ANSWERED", "NO_PERMISSION", "NO_DATA", "NOT_SUPPORTED", "OFF_TOPIC")) {
            answer.set(AskResponse.newBuilder().setAnswer("x").addSuggestions(SUGGESTION)
                .setOutcome(AnswerOutcome.valueOf("ANSWER_OUTCOME_" + outcome)).build());
            ask(Map.of("question", "hola")).expectStatus().isOk().expectBody()
                .jsonPath("$.data.outcome").isEqualTo(outcome)
                .jsonPath("$.data.suggestions[0].label").isEqualTo("Buscar una factura");
        }
        answer.set(AskResponse.newBuilder().setAnswer("x").build());
        ask(Map.of("question", "hola")).expectStatus().isEqualTo(500);
    }

    @Test
    void rejectsInvalidShape() {
        var message = Map.of("author", "USER", "text", "hola");
        for (Map<String, ?> body : List.of(
                Map.<String, Object>of(),
                Map.of("question", " "),
                Map.of("question", "x".repeat(1001)),
                Map.of("question", "hola", "companyId", 99),
                Map.of("question", "hola", "history", Collections.nCopies(11, message)),
                Map.of("question", "hola", "history", List.of("texto")),
                Map.of("question", "hola", "history", List.of(Map.of("author", "SYSTEM", "text", "hola"))),
                Map.of("question", "hola", "history", List.of(Map.of("text", "hola"))))) {
            ask(body).expectStatus().isBadRequest();
        }
        ask(Map.of("question", "hola", "history", List.of(Map.of("author", "USER", "text", "x".repeat(4001)))))
            .expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("history[0].text: Must be 4000 characters or fewer");
        webClient.get().uri("/companies/abc/assistant/capabilities").header("Authorization", TOKEN).exchange()
            .expectStatus().isBadRequest();
        assertTrue(asked.isEmpty());
    }

    @Test
    void mapsServiceErrors() {
        failWith.set(Status.PERMISSION_DENIED.withDescription("No tiene acceso a esta empresa"));
        ask(Map.of("question", "hola")).expectStatus().isForbidden();
        failWith.set(Status.RESOURCE_EXHAUSTED.withDescription("planLimitReached"));
        ask(Map.of("question", "hola")).expectStatus().isEqualTo(429);
        failWith.set(Status.UNAVAILABLE);
        ask(Map.of("question", "hola")).expectStatus().isEqualTo(503);
    }

    private final class Backend extends AssistantServiceGrpc.AssistantServiceImplBase {

        @Override
        public void getCapabilities(GetCapabilitiesRequest request, StreamObserver<CapabilitiesResponse> observer) {
            companies.add(request.getCompanyId());
            languages.add(request.getLanguage());
            observer.onNext(CapabilitiesResponse.newBuilder().setAvailable(true).addStarters(SUGGESTION)
                .addTopics(Topic.newBuilder().setId("invoices").setName("Facturas").addSuggestions(SUGGESTION)).build());
            observer.onCompleted();
        }

        @Override
        public void ask(AskRequest request, StreamObserver<AskResponse> observer) {
            asked.add(request);
            if (failWith.get() != null) {
                observer.onError(failWith.get().asRuntimeException());
                return;
            }
            observer.onNext(answer.get());
            observer.onCompleted();
        }
    }
}
