package com.sanigest.gateway.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Checks every response of the controller tests against the OpenAPI document: that {@link ResponseBodyType}, {@link AllowedValues} and
 * {@code @Nullable} say what the endpoint really sends. If they do not, the test gets a 500 and the log has the
 * problems.
 */
public final class ContractCheck implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(ContractCheck.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode DOCUMENT = JSON.valueToTree(OpenApiDocument.build());

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return chain.filter(exchange.mutate().response(new Checked(exchange)).build());
    }

    private static final class Checked extends ServerHttpResponseDecorator {

        private final ServerWebExchange exchange;

        Checked(ServerWebExchange exchange) {
            super(exchange.getResponse());
            this.exchange = exchange;
        }

        @Override
        public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
            ServerHttpResponse response = getDelegate();
            boolean json = MediaType.APPLICATION_JSON.isCompatibleWith(response.getHeaders().getContentType());
            if (!json || !(exchange.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod method)) {
                return response.writeWith(body);
            }
            boolean success = response.getStatusCode() == null || response.getStatusCode().is2xxSuccessful();
            return response.writeWith(DataBufferUtils.join(body).map(buffer -> {
                var bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                DataBufferUtils.release(buffer);
                var problems = problems(method, success, bytes);
                if (problems.isEmpty()) return response.bufferFactory().wrap(bytes);
                String text = "The response is not the one in the OpenAPI document (" + method.getShortLogMessage() + "):\n  "
                    + String.join("\n  ", problems);
                log.error(text);
                response.setStatusCode(HttpStatus.INTERNAL_SERVER_ERROR);
                response.getHeaders().setContentLength(text.getBytes(StandardCharsets.UTF_8).length);
                return response.bufferFactory().wrap(text.getBytes(StandardCharsets.UTF_8));
            }));
        }
    }

    private static List<String> problems(HandlerMethod method, boolean success, byte[] body) {
        String id = method.getBeanType().getSimpleName().replace("GatewayController", "") + "." + method.getMethod().getName();
        for (var path : DOCUMENT.get("paths")) {
            for (var operation : path) {
                if (!operation.get("operationId").asText().equals(id)) continue;
                var problems = new ArrayList<String>();
                try {
                    check(operation.at("/responses/" + (success ? "2XX" : "default") + "/content/application~1json/schema"),
                        JSON.readTree(body), "", problems);
                } catch (IOException exception) {
                    problems.add("it is not JSON");
                }
                return problems;
            }
        }
        return List.of("the operation " + id + " is not in the document");
    }

    private static void check(JsonNode schema, JsonNode value, String at, List<String> problems) {
        if (schema.has("$ref")) {
            check(DOCUMENT.at(schema.get("$ref").asText().substring(1)), value, at, problems);
        } else if (schema.has("oneOf")) {
            if (!value.isNull()) check(schema.get("oneOf").get(0), value, at, problems);
        } else if (schema.has("enum") && !contains(schema.get("enum"), value)) {
            problems.add(at + " is " + value + " and it has to be one of " + schema.get("enum"));
        } else if (schema.has("type") && !isOf(schema.get("type"), value)) {
            problems.add(at + " is " + value + " and it has to be " + schema.get("type"));
        } else if (value.isArray() && schema.has("items")) {
            for (int i = 0; i < value.size(); i++) check(schema.get("items"), value.get(i), at + "[" + i + "]", problems);
        } else if (value.isObject() && schema.has("properties")) {
            schema.path("required").forEach(name -> {
                if (!value.has(name.asText())) problems.add(at + "." + name.asText() + " is missing");
            });
            value.properties().forEach(property -> {
                var expected = schema.get("properties").get(property.getKey());
                if (expected == null) problems.add(at + "." + property.getKey() + " is not in the document");
                else check(expected, property.getValue(), at + "." + property.getKey(), problems);
            });
        } else if (value.isObject() && schema.has("additionalProperties")) {
            value.properties().forEach(property ->
                check(schema.get("additionalProperties"), property.getValue(), at + "." + property.getKey(), problems));
        }
    }

    private static boolean contains(JsonNode values, JsonNode value) {
        for (var allowed : values) if (allowed.equals(value)) return true;
        return false;
    }

    private static boolean isOf(JsonNode type, JsonNode value) {
        if (type.isArray()) {
            for (var one : type) if (isOf(one, value)) return true;
            return false;
        }
        return switch (type.asText()) {
            case "null" -> value.isNull();
            case "string" -> value.isTextual();
            case "boolean" -> value.isBoolean();
            case "integer" -> value.isIntegralNumber();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> false;
        };
    }
}
