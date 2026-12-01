package com.sanigest.messaging.kafka.producer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Serializes and publishes events, exposing Kafka delivery failures to callers. */
public final class KafkaEventPublisher implements AutoCloseable {
    private final KafkaProducer<String, String> producer;
    private final ObjectMapper mapper;

    public KafkaEventPublisher(Properties properties, ObjectMapper mapper) {
        this.producer = new KafkaProducer<>(properties);
        this.mapper = mapper;
    }

    public CompletionStage<Void> publish(String topic, DomainEvent event) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(event, "event");
        CompletableFuture<Void> result = new CompletableFuture<>();
        try {
            String json = mapper.writeValueAsString(event);
            producer.send(new ProducerRecord<>(topic, Objects.requireNonNull(event.id(), "event.id"), json),
                (metadata, error) -> { if (error == null) result.complete(null); else result.completeExceptionally(error); });
        } catch (Exception error) {
            result.completeExceptionally(error);
        }
        return result;
    }

    @Override public void close() { producer.close(); }
}
