package com.sanigest.messaging.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sanigest.messaging.kafka.config.KafkaMessagingConfig;
import com.sanigest.messaging.kafka.consumer.KafkaConsumerSubscription;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.EventHandler;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.messaging.kafka.producer.KafkaEventPublisher;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** Facade coordinating the publisher and independent subscriptions. */
public final class KafkaMessagingService implements MessagingService {
    private final KafkaMessagingConfig config;
    private final KafkaEventPublisher publisher;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    private boolean closed;

    public KafkaMessagingService(String bootstrapServers, String groupId, Properties extraProperties) {
        config = new KafkaMessagingConfig(bootstrapServers, groupId, extraProperties);
        publisher = new KafkaEventPublisher(config.producerProperties(), mapper);
    }

    public KafkaMessagingService(String bootstrapServers, String groupId) {
        this(bootstrapServers, groupId, new Properties());
    }

    @Override public synchronized CompletionStage<Void> publish(String topic, DomainEvent event) {
        ensureOpen();
        return publisher.publish(topic, event);
    }

    @Override public synchronized <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler) {
        ensureOpen();
        AtomicReference<Subscription> reference = new AtomicReference<>();
        var subscription = new KafkaConsumerSubscription<>(Objects.requireNonNull(topic), Objects.requireNonNull(eventType),
            Objects.requireNonNull(handler), config.consumerProperties(), mapper, () -> subscriptions.remove(reference.get()));
        reference.set(subscription);
        subscriptions.add(subscription);
        subscription.start();
        return subscription;
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Messaging service is closed");
    }

    @Override public void close() {
        List<Subscription> snapshot;
        synchronized (this) {
            if (closed) return;
            closed = true;
            snapshot = List.copyOf(subscriptions);
        }
        snapshot.forEach(Subscription::close);
        publisher.close();
    }
}

