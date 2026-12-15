package com.sanigest.company.mappers;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serializa contratos de eventos a JSON con un mapper propio, independiente de la configuración web, para que
 * el formato del evento no cambie si se ajusta {@code spring.jackson.*}. Formato: fechas ISO-8601 (UTC), UUID
 * como texto, componentes de record como propiedades. Siempre produce un objeto JSON.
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
            // Sin el mensaje de Jackson: podría incluir fragmentos del payload.
            throw new OutboxSerializationException("No se pudo serializar el payload del evento");
        }
    }

    public static class OutboxSerializationException extends IllegalStateException {
        public OutboxSerializationException(String message) {
            super(message);
        }
    }
}
