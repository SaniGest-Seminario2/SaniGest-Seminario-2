package com.sanigest.messaging.kafka.contract;

/** Common metadata for events exchanged between services. */
public interface DomainEvent {
    String id();
}
