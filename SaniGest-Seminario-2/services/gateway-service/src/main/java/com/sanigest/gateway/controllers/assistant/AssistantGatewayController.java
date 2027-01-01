package com.sanigest.gateway.controllers.assistant;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.assistant.v1.AskRequest;
import com.sanigest.contract.assistant.v1.ChatAuthor;
import com.sanigest.contract.assistant.v1.ChatMessage;
import com.sanigest.contract.assistant.v1.GetCapabilitiesRequest;
import com.sanigest.gateway.dtos.assistant.AssistantBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.assistant.AssistantRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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

    static final String CAPABILITIES_MESSAGE = "Assistant topics retrieved";
    static final String ANSWER_MESSAGE = "Answer of the assistant";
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
    @ResponseBodyType(AssistantBodies.Capabilities.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getCapabilities(@PathVariable("companyId") String companyId,
            @RequestParam(value = "language", required = false) String language,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long company = validator.companyId(companyId);
        String supported = parseLanguage(validator, language);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetCapabilitiesRequest.newBuilder().setCompanyId(company).setLanguage(supported).build();
        return unary("GetAssistantCapabilities", observer -> client.getCapabilities(request, authorization, observer),
            HttpStatus.OK, CAPABILITIES_MESSAGE, AssistantRestMapper::toCapabilities);
    }

    @PostMapping("/ask")
    @ResponseBodyType(AssistantBodies.Answer.class)
    public Mono<ResponseEntity<ApiResponse<?>>> ask(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, FIELDS);
            var request = AskRequest.newBuilder().setCompanyId(validator.companyId(companyId));
            String question = parseText(validator, json, "", "question", MAX_QUESTION);
            List<Map<String, Object>> history = validator.objectList(json, "history", MAX_HISTORY);
            for (int i = 0; i < history.size(); i++) {
                if (history.get(i) != null) {
                    parseMessage(validator, "history[" + i + "]", history.get(i), request);
                }
            }
            request.setLanguage(parseLanguage(validator, validator.optionalText(json, "language")));
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            request.setQuestion(question);
            return unary("AskAssistant", observer -> client.ask(request.build(), authorization, observer),
                HttpStatus.OK, ANSWER_MESSAGE, AssistantRestMapper::toAnswer);
        });
    }

    /** Interface language of whoever asks; absent ⇒ empty, which Assistant Service answers in Spanish. */
    private static String parseLanguage(RequestValidator validator, String value) {
        return validator.enumParam("language", value, candidate -> LANGUAGES.contains(candidate) ? candidate : null, "",
            "es-DO, en-US");
    }

    private static void parseMessage(RequestValidator root, String path, Map<String, Object> json,
        AskRequest.Builder request) {
        var validator = root.atPath(path);
        validator.onlyAllowed(json, MESSAGE_FIELDS);
        String author = validator.requiredText(json, "author");
        ChatAuthor parsed = validator.enumParam("author", author, AUTHORS::get, ChatAuthor.CHAT_AUTHOR_UNSPECIFIED,
            "USER, ASSISTANT");
        String text = parseText(validator, json, path + ".", "text", MAX_HISTORY_TEXT);
        if (text != null) {
            request.addHistory(ChatMessage.newBuilder().setAuthor(parsed).setText(text));
        }
    }

    private static String parseText(RequestValidator validator, Map<String, Object> json, String prefix, String field,
        int max) {
        String value = validator.requiredText(json, field);
        // Characters are counted, not UTF-16 units, same as Assistant Service.
        if (value != null && value.codePointCount(0, value.length()) > max) {
            validator.add(prefix + field + ": maxCharacters(max=" + max + ")");
            return null;
        }
        return value;
    }
}
