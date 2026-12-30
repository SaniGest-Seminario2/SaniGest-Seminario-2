package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.assistant.v1.AskRequest;
import com.sanigest.contract.assistant.v1.ChatAuthor;
import com.sanigest.contract.assistant.v1.ChatMessage;
import com.sanigest.contract.assistant.v1.GetCapabilitiesRequest;
import com.sanigest.gateway.dtos.AssistantBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.AssistantRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.assistant.AssistantServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * A company's assistant. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to
 * Assistant Service, which answers only with what the asker's role allows. The company comes from the route, never
 * from the text. See docs/assistant-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/assistant")
public class AssistantGatewayController {

    static final String CAPABILITIES_MESSAGE = "Temas del asistente obtenidos";
    static final String ANSWER_MESSAGE = "Respuesta del asistente";
    static final int MAX_QUESTION = 1000;
    static final int MAX_HISTORY = 10;
    static final int MAX_HISTORY_TEXT = 4000;
    private static final Set<String> FIELDS = Set.of("question", "history", "language");
    private static final Set<String> MESSAGE_FIELDS = Set.of("author", "text");
    private static final Map<String, ChatAuthor> AUTHORS = Map.of(
        "USER", ChatAuthor.CHAT_AUTHOR_USER, "ASSISTANT", ChatAuthor.CHAT_AUTHOR_ASSISTANT);

    private static final Set<String> LANGUAGES = Set.of("es-DO", "en-US");

    private final AssistantServiceClient client;

    public AssistantGatewayController(AssistantServiceClient client) {
        this.client = client;
    }

    @GetMapping("/capabilities")
    @Returns(AssistantBodies.Capabilities.class)
    public Mono<ResponseEntity<ApiResponse<?>>> capabilities(@PathVariable("companyId") String companyId,
            @RequestParam(value = "language", required = false) String language,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long company = shape.companyId(companyId);
        String supported = language(shape, language);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetCapabilitiesRequest.newBuilder().setCompanyId(company).setLanguage(supported).build();
        return unary("GetAssistantCapabilities", observer -> client.getCapabilities(request, authorization, observer),
            HttpStatus.OK, CAPABILITIES_MESSAGE, AssistantRestMapper::toCapabilities);
    }

    @PostMapping("/ask")
    @Returns(AssistantBodies.Answer.class)
    public Mono<ResponseEntity<ApiResponse<?>>> ask(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, FIELDS);
            var request = AskRequest.newBuilder().setCompanyId(shape.companyId(companyId));
            String question = text(shape, json, "", "question", MAX_QUESTION);
            List<Map<String, Object>> history = shape.objectList(json, "history", MAX_HISTORY);
            for (int i = 0; i < history.size(); i++) {
                if (history.get(i) != null) {
                    message(shape, "history[" + i + "]", history.get(i), request);
                }
            }
            request.setLanguage(language(shape, shape.optionalText(json, "language")));
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            request.setQuestion(question);
            return unary("AskAssistant", observer -> client.ask(request.build(), authorization, observer),
                HttpStatus.OK, ANSWER_MESSAGE, AssistantRestMapper::toAnswer);
        });
    }

    /** Interface language of whoever asks; absent ⇒ empty, which Assistant Service answers in Spanish. */
    private static String language(RequestShape shape, String value) {
        return shape.enumParam("language", value, v -> LANGUAGES.contains(v) ? v : null, "", "es-DO, en-US");
    }

    private static void message(RequestShape root, String path, Map<String, Object> json, AskRequest.Builder request) {
        var shape = root.nested(path);
        shape.onlyAllowed(json, MESSAGE_FIELDS);
        String author = shape.requiredText(json, "author");
        ChatAuthor parsed = shape.enumParam("author", author, AUTHORS::get, ChatAuthor.CHAT_AUTHOR_UNSPECIFIED,
            "USER, ASSISTANT");
        String text = text(shape, json, path + ".", "text", MAX_HISTORY_TEXT);
        if (text != null) {
            request.addHistory(ChatMessage.newBuilder().setAuthor(parsed).setText(text));
        }
    }

    private static String text(RequestShape shape, Map<String, Object> json, String prefix, String field, int max) {
        String value = shape.requiredText(json, field);
        // Characters are counted, not UTF-16 units, same as Assistant Service.
        if (value != null && value.codePointCount(0, value.length()) > max) {
            shape.add(prefix + field + ": Debe tener como máximo " + max + " caracteres");
            return null;
        }
        return value;
    }
}
