package com.sanigest.notification.config.properties;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class NotificationKafkaPropertiesTest {

    private static NotificationKafkaProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
            .bindOrCreate("notification.kafka", NotificationKafkaProperties.class);
    }

    @Test
    void defaultsMatchTheContract() {
        var kafkaProperties = bind(Map.of());
        assertTrue(kafkaProperties.consumer().enabled());
        assertEquals("sanigest-notification-service-v1", kafkaProperties.consumer().groupId());
        assertEquals("company.invitation.delivery.v1", kafkaProperties.consumer().invitationTopic());
        var client = kafkaProperties.clientProperties();
        assertEquals("false", client.get("enable.auto.commit"));
        assertEquals("false", client.get("allow.auto.create.topics"));
        assertEquals("earliest", client.get("auto.offset.reset"));
        assertEquals("300000", client.get("max.poll.interval.ms"));
        var options = kafkaProperties.consumerOptions();
        assertEquals(Duration.ofSeconds(1), options.initialBackoff());
        assertEquals(Duration.ofSeconds(30), options.maxBackoff());
    }

    @Test
    void protectedKafkaSettingsCannotBeOverridden() {
        for (String key : new String[] {"enable.auto.commit", "group.id", "value.deserializer", "Bootstrap.Servers"}) {
            var exception = assertThrows(Exception.class,
                () -> bind(Map.of("notification.kafka.properties[" + key + "]", "x")), key);
            assertTrue(rootMessage(exception).contains("no puede definir"), key);
        }
        var tls = bind(Map.of("notification.kafka.properties[security.protocol]", "SSL"));
        assertEquals("SSL", tls.clientProperties().get("security.protocol"));
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(Exception.class, () -> bind(Map.of("notification.kafka.consumer.auto-offset-reset", "none")));
        assertThrows(Exception.class, () -> bind(Map.of("notification.kafka.consumer.max-poll-records", "0")));
        assertThrows(Exception.class, () -> bind(Map.of("notification.kafka.consumer.group-id", " ")));
        assertThrows(Exception.class, () -> bind(Map.of("notification.kafka.retry.max-backoff", "200ms")),
            "max-backoff < initial-backoff");
        assertThrows(Exception.class, () -> bind(Map.of("notification.kafka.retry.max-backoff", "3m")),
            "max-backoff too close to max-poll-interval");
    }

    @Test
    void toStringHidesPropertyValues() {
        var kafkaProperties = bind(Map.of("notification.kafka.properties[sasl.jaas.config]", "secreto-jaas"));
        assertFalse(kafkaProperties.toString().contains("secreto-jaas"));
    }

    private static String rootMessage(Throwable throwable) {
        while (throwable.getCause() != null) throwable = throwable.getCause();
        return String.valueOf(throwable.getMessage());
    }
}
