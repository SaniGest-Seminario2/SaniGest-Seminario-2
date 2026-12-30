package com.sanigest.messaging.kafka.contract;

import java.util.concurrent.CompletionStage;

/**
 * Publishing and subscribing to events. All the {@code publish} variants return a {@link CompletionStage}
 * that completes only when Kafka confirms the record according to the producer's configuration
 * ({@code acks}), or exceptionally if publishing fails.
 */
public interface MessagingService extends AutoCloseable {

    /** Publishes the event serialized as JSON using {@code event.id()} as the Kafka key. */
    CompletionStage<Void> publish(String topic, DomainEvent event);

    /**
     * Publishes the event serialized as JSON with an explicit partition key. It keeps {@code event.id()} in the
     * payload and adds it as the {@value #EVENT_ID_HEADER} header.
     */
    CompletionStage<Void> publish(String topic, String partitionKey, DomainEvent event);

    /**
     * Publishes an already serialized event (for example, from an outbox) without serializing it again: the
     * record's value is exactly {@code jsonPayload}. The JSON must be an object; if it is not, the result
     * fails with {@link IllegalArgumentException} and nothing is sent. {@code eventId} is added as the
     * {@value #EVENT_ID_HEADER} header and no new identifier is generated.
     */
    CompletionStage<Void> publishSerialized(String topic, String partitionKey, String eventId, String jsonPayload);

    <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler);

    /**
     * Subscribes a {@link RecordHandler} that receives each record without deserializing and with its metadata
     * (topic, partition, offset, headers). It commits the offset only when the handler finishes correctly and,
     * on a failure, pauses only that partition with exponential backoff and jitter, without blocking the
     * polling. The consumer is created on its own thread and retried if the broker is not available at startup.
     * <p>
     * Default method so as not to break other implementations of this interface; {@code KafkaMessagingService}
     * implements it.
     */
    default Subscription subscribeRecords(String topic, ConsumerOptions options, RecordHandler handler) {
        throw new UnsupportedOperationException("subscribeRecords no está soportado por esta implementación");
    }

    @Override void close();

    /** Kafka header with the event's identifier (UTF-8). */
    String EVENT_ID_HEADER = "event-id";
}
