package com.sanigest.messaging.kafka.contract;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Registro Kafka recibido sin deserializar, con su metadata de transporte. El consumidor decide cómo
 * interpretar {@code value}: la librería no instancia clases a partir del contenido del mensaje.
 *
 * @param value     valor del registro como texto UTF-8; {@code null} si es un tombstone
 * @param timestamp marca de tiempo del registro según Kafka
 * @param headers   cabeceras como texto UTF-8 (último valor de cada nombre; las cabeceras nulas se omiten)
 */
public record IncomingRecord(
    String topic,
    int partition,
    long offset,
    String key,
    String value,
    Instant timestamp,
    Map<String, String> headers
) {
    public IncomingRecord {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(timestamp, "timestamp");
        headers = Map.copyOf(Objects.requireNonNull(headers, "headers"));
    }

    /** Valor de la cabecera o {@code null}. */
    public String header(String name) {
        return headers.get(name);
    }

    /** Sin clave, valor ni cabeceras: pueden contener datos personales o material cifrado. */
    @Override
    public String toString() {
        return "IncomingRecord[topic=" + topic + ", partition=" + partition + ", offset=" + offset + "]";
    }
}
