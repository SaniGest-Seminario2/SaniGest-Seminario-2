package com.sanigest.notification.dtos;

import java.time.Instant;
import java.util.Objects;

/**
 * Metadata de transporte de un registro consumido. Sirve para auditoría y diagnóstico; nunca para identificar
 * el evento (el mismo {@code eventId} puede llegar en otros offsets).
 *
 * @param consumerName    consumidor lógico estable (no el host ni el worker)
 * @param recordTimestamp marca de tiempo del registro en Kafka
 * @param receivedAt      instante local de recepción
 * @param payloadSha256   SHA-256 hexadecimal de los bytes UTF-8 del valor, o {@code null} si no hay valor
 * @param payloadBytes    tamaño del valor en bytes UTF-8 (0 si no hay valor)
 */
public record KafkaRecordMetadata(
    String consumerName,
    String topic,
    int partition,
    long offset,
    Instant recordTimestamp,
    Instant receivedAt,
    String payloadSha256,
    int payloadBytes
) {
    public KafkaRecordMetadata {
        Objects.requireNonNull(consumerName, "consumerName");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(recordTimestamp, "recordTimestamp");
        Objects.requireNonNull(receivedAt, "receivedAt");
        if (partition < 0 || offset < 0 || payloadBytes < 0) {
            throw new IllegalArgumentException("Metadata de transporte inválida");
        }
    }

    /** Coordenadas para logs: sin contenido del mensaje. */
    public String coordinates() {
        return topic + "-" + partition + "@" + offset;
    }
}
