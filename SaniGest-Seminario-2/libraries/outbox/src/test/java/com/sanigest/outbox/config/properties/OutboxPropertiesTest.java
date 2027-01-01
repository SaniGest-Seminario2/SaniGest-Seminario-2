package com.sanigest.outbox.config.properties;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

class OutboxPropertiesTest {

    private static OutboxProperties.Kafka kafka(Map<String, String> extra) {
        return new OutboxProperties.Kafka("localhost:9092", "", Duration.ofSeconds(5), Duration.ofSeconds(10),
            Duration.ofSeconds(3), Duration.ofSeconds(5), extra);
    }

    private static OutboxProperties props(Duration lease, Duration publishTimeout) {
        return new OutboxProperties(true, Duration.ofSeconds(2), 50, lease, publishTimeout, 10, Duration.ofSeconds(5),
            Duration.ofMinutes(30), Duration.ofSeconds(5), kafka(null), "audit.events.v1");
    }

    @Test
    void acceptsDefaults() {
        assertDoesNotThrow(() -> props(Duration.ofMinutes(2), Duration.ofSeconds(15)));
    }

    @Test
    void publishTimeoutMustExceedKafkaCompletionAndLeaseMustCoverIt() {
        assertThrows(IllegalArgumentException.class, () -> props(Duration.ofMinutes(2), Duration.ofSeconds(13)));
        assertThrows(IllegalArgumentException.class, () -> props(Duration.ofSeconds(20), Duration.ofSeconds(15)));
    }

    @Test
    void protectedProducerKeysCannotBeOverridden() {
        assertThrows(IllegalArgumentException.class, () -> kafka(Map.of("acks", "1")));
        var kafka = kafka(Map.of("security.protocol", "SSL"));
        var client = kafka.clientProperties("billing-service-outbox");
        assertEquals("all", client.get("acks"));
        assertEquals("true", client.get("enable.idempotence"));
        assertEquals("SSL", client.get("security.protocol"));
    }
}
