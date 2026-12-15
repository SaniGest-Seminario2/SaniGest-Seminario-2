package com.sanigest.messaging.kafka.config;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import java.util.Objects;
import java.util.Properties;

/** Builds the Kafka client properties shared by the messaging components. */
public final class KafkaMessagingConfig {
    private final Properties common = new Properties();
    private final String groupId;

    public KafkaMessagingConfig(String bootstrapServers, String groupId, Properties extraProperties) {
        common.putAll(Objects.requireNonNull(extraProperties, "extraProperties"));
        common.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Objects.requireNonNull(bootstrapServers, "bootstrapServers"));
        this.groupId = Objects.requireNonNull(groupId, "groupId");
    }

    public Properties producerProperties() {
        Properties properties = copy();
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return properties;
    }

    public Properties consumerProperties() {
        Properties properties = copy();
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        return properties;
    }

    private Properties copy() {
        Properties properties = new Properties();
        properties.putAll(common);
        return properties;
    }
}
