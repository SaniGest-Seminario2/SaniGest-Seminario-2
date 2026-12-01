package com.sanigest.messaging.kafka.contract;

import java.util.concurrent.CompletionStage;

public interface MessagingService extends AutoCloseable {
    CompletionStage<Void> publish(String topic, DomainEvent event);
    <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler);
    @Override void close();
}
