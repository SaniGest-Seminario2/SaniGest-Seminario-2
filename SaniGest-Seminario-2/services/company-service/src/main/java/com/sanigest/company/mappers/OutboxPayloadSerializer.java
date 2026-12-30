package com.sanigest.company.mappers;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serializes event contracts to JSON with its own mapper, independent of the web configuration, so that the
 * event's format does not change if {@code spring.jackson.*} is adjusted. Format: ISO-8601 dates (UTC), UUIDs
 * as text, record components as properties. It always produces a JSON object.
 */
@Component
public class OutboxPayloadSerializer {

    private final JsonMapper mapper = JsonMapper.builder().build();

    public String toJson(Object payload) {
        try {
            String json = mapper.writeValueAsString(payload);
            if (!mapper.readTree(json).isObject()) {
                throw new OutboxSerializationException("El payload del evento debe ser un objeto JSON");
            }
            return json;
        } catch (JacksonException e) {
            // Without Jackson's message: it could include fragments of the payload.
            throw new OutboxSerializationException("No se pudo serializar el payload del evento");
        }
    }

    public static class OutboxSerializationException extends IllegalStateException {
        public OutboxSerializationException(String message) {
            super(message);
        }
    }
}
