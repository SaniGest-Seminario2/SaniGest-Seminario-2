package com.sanigest.messaging.kafka.producer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.MessagingService;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Serializes and publishes events with a single reused producer. The result completes in Kafka's callback,
 * that is, after the broker's confirmation, and propagates delivery errors to the caller.
 */
public final class KafkaEventPublisher implements AutoCloseable {
    private final Producer<String, String> producer;
    private final ObjectMapper mapper;
    private final Duration closeTimeout;

    public KafkaEventPublisher(Properties properties, ObjectMapper mapper) {
        this(new KafkaProducer<>(properties), mapper, null);
    }

    /**
     * @param closeTimeout maximum wait of {@link #close()} to send pending records; {@code null} keeps the
     * Kafka client's default behavior
     */
    public KafkaEventPublisher(Properties properties, ObjectMapper mapper, Duration closeTimeout) {
        this(new KafkaProducer<>(properties), mapper, closeTimeout);
    }

    /** For tests: allows injecting a producer (for example, {@code MockProducer}). */
    public KafkaEventPublisher(Producer<String, String> producer, ObjectMapper mapper, Duration closeTimeout) {
        this.producer = Objects.requireNonNull(producer, "producer");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        if (closeTimeout != null && closeTimeout.isNegative()) {
            throw new IllegalArgumentException("closeTimeout no puede ser negativo");
        }
        this.closeTimeout = closeTimeout;
    }

    public CompletionStage<Void> publish(String topic, DomainEvent event) {
        Objects.requireNonNull(event, "event");
        return publish(topic, event.id(), event);
    }

    /** Null arguments are programming errors and are thrown immediately, as before. */
    public CompletionStage<Void> publish(String topic, String partitionKey, DomainEvent event) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(partitionKey, "partitionKey");
        Objects.requireNonNull(event, "event");
        String eventId = Objects.requireNonNull(event.id(), "event.id");
        try {
            return send(topic, partitionKey, eventId, mapper.writeValueAsString(event));
        } catch (Exception error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    public CompletionStage<Void> publishSerialized(String topic, String partitionKey, String eventId, String jsonPayload) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(partitionKey, "partitionKey");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(jsonPayload, "jsonPayload");
        try {
            JsonNode node;
            try {
                node = mapper.readTree(jsonPayload);
            } catch (Exception invalid) {
                // Without the original message: it could quote part of the payload.
                return CompletableFuture.failedFuture(new IllegalArgumentException("The payload is not valid JSON"));
            }
            if (node == null || !node.isObject()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("The payload must be a JSON object"));
            }
            return send(topic, partitionKey, eventId, jsonPayload);
        } catch (Exception error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    private CompletionStage<Void> send(String topic, String key, String eventId, String value) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, value);
        record.headers().add(MessagingService.EVENT_ID_HEADER, eventId.getBytes(StandardCharsets.UTF_8));
        try {
            producer.send(record, (metadata, error) -> {
                if (error == null) result.complete(null);
                else result.completeExceptionally(error);
            });
        } catch (Exception error) {
            // send() can fail synchronously (e.g. max.block.ms exhausted waiting for metadata).
            result.completeExceptionally(error);
        }
        return result;
    }

    @Override public void close() {
        if (closeTimeout == null) producer.close();
        else producer.close(closeTimeout);
    }
}
