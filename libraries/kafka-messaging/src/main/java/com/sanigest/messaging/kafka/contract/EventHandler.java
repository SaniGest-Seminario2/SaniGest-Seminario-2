package com.sanigest.messaging.kafka.contract;

@FunctionalInterface
public interface EventHandler<T extends DomainEvent> {
    void handle(T event) throws Exception;
}
