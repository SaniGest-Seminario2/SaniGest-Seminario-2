package com.sanigest.messaging.kafka.contract;

/** A running subscription. Closing it stops its consumer. */
public interface Subscription extends AutoCloseable {
    @Override void close();
}
