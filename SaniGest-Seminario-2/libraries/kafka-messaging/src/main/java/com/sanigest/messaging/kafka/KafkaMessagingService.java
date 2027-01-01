package com.sanigest.messaging.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sanigest.messaging.kafka.config.KafkaMessagingConfig;
import com.sanigest.messaging.kafka.consumer.KafkaConsumerSubscription;
import com.sanigest.messaging.kafka.consumer.KafkaRecordSubscription;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.EventHandler;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.RecordHandler;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.messaging.kafka.producer.KafkaEventPublisher;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.KafkaConsumer;

/** Facade coordinating the publisher and independent subscriptions. */
public final class KafkaMessagingService implements MessagingService {
    private final KafkaMessagingConfig config;
    /** {@code null} in an instance created with {@link #forConsumers}: there is no producer. */
    private final KafkaEventPublisher publisher;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    // volatile: publish is not synchronized, so that a wait for metadata (max.block.ms) in one send does
    // not block other threads' concurrent sends. KafkaProducer is thread-safe.
    private volatile boolean closed;

    public KafkaMessagingService(String bootstrapServers, String groupId, Properties extraProperties) {
        this(bootstrapServers, groupId, extraProperties, null);
    }

    /**
     * @param closeTimeout maximum wait of the producer when closing; {@code null} uses Kafka's default value
     */
    public KafkaMessagingService(String bootstrapServers, String groupId, Properties extraProperties, Duration closeTimeout) {
        config = new KafkaMessagingConfig(bootstrapServers, groupId, extraProperties);
        publisher = new KafkaEventPublisher(config.producerProperties(), mapper, closeTimeout);
    }

    public KafkaMessagingService(String bootstrapServers, String groupId) {
        this(bootstrapServers, groupId, new Properties());
    }

    private KafkaMessagingService(KafkaMessagingConfig config) {
        this.config = config;
        this.publisher = null;
    }

    /**
     * Consume-only instance: it neither creates a producer nor opens connections when built. The
     * {@code publish*} operations fail with {@link IllegalStateException}. Consumers are created on
     * subscribing.
     */
    public static KafkaMessagingService forConsumers(String bootstrapServers, String groupId, Properties extraProperties) {
        return new KafkaMessagingService(new KafkaMessagingConfig(bootstrapServers, groupId, extraProperties));
    }

    @Override public CompletionStage<Void> publish(String topic, DomainEvent event) {
        if (closed) return closedFailure();
        if (publisher == null) return noPublisherFailure();
        return publisher.publish(topic, event);
    }

    @Override public CompletionStage<Void> publish(String topic, String partitionKey, DomainEvent event) {
        if (closed) return closedFailure();
        if (publisher == null) return noPublisherFailure();
        return publisher.publish(topic, partitionKey, event);
    }

    @Override public CompletionStage<Void> publishSerialized(String topic, String partitionKey, String eventId, String jsonPayload) {
        if (closed) return closedFailure();
        if (publisher == null) return noPublisherFailure();
        return publisher.publishSerialized(topic, partitionKey, eventId, jsonPayload);
    }

    @Override public synchronized <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler) {
        if (closed) throw new IllegalStateException("Messaging service is closed");
        AtomicReference<Subscription> reference = new AtomicReference<>();
        var subscription = new KafkaConsumerSubscription<>(Objects.requireNonNull(topic), Objects.requireNonNull(eventType),
            Objects.requireNonNull(handler), config.consumerProperties(), mapper, () -> subscriptions.remove(reference.get()));
        reference.set(subscription);
        subscriptions.add(subscription);
        subscription.start();
        return subscription;
    }

    @Override public synchronized Subscription subscribeRecords(String topic, ConsumerOptions options, RecordHandler handler) {
        if (closed) throw new IllegalStateException("Messaging service is closed");
        AtomicReference<Subscription> reference = new AtomicReference<>();
        var subscription = new KafkaRecordSubscription(Objects.requireNonNull(topic, "topic"),
            Objects.requireNonNull(options, "options"), Objects.requireNonNull(handler, "handler"),
            () -> new KafkaConsumer<>(config.consumerProperties()), () -> subscriptions.remove(reference.get()));
        reference.set(subscription);
        subscriptions.add(subscription);
        subscription.start();
        return subscription;
    }

    private static CompletionStage<Void> noPublisherFailure() {
        return CompletableFuture.failedFuture(new IllegalStateException("Messaging service created for consumers only"));
    }

    private static CompletionStage<Void> closedFailure() {
        return CompletableFuture.failedFuture(new IllegalStateException("Messaging service is closed"));
    }

    @Override public void close() {
        List<Subscription> snapshot;
        synchronized (this) {
            if (closed) return;
            closed = true;
            snapshot = List.copyOf(subscriptions);
        }
        snapshot.forEach(Subscription::close);
        if (publisher != null) publisher.close();
    }
}
