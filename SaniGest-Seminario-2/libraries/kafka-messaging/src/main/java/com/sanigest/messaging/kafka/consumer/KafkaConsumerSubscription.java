package com.sanigest.messaging.kafka.consumer;

import com.sanigest.messaging.kafka.contract.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class KafkaConsumerSubscription<T extends DomainEvent> implements Subscription, Runnable {
        private static final Logger LOG = Logger.getLogger(KafkaConsumerSubscription.class.getName());
        private final ObjectMapper mapper;
        private final Runnable onClose;
        private final String topic;
        private final Class<T> eventType;
        private final EventHandler<T> handler;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final KafkaConsumer<String, String> consumer;
        private final Thread thread;

        public KafkaConsumerSubscription(String topic, Class<T> eventType, EventHandler<T> handler, Properties consumerProperties, ObjectMapper mapper, Runnable onClose) {
            this.mapper = mapper;
            this.onClose = onClose;
            this.topic = topic;
            this.eventType = eventType;
            this.handler = handler;
            consumer = new KafkaConsumer<>(consumerProperties);
            thread = new Thread(this, "kafka-consumer-" + topic);
            thread.setDaemon(true);
        }

        public void start() { thread.start(); }

        @Override public void run() {
            try {
                consumer.subscribe(List.of(topic));
                while (running.get()) {
                    ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                    for (ConsumerRecord<String, String> record : records) {
                        if (!running.get()) break;
                        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
                        try {
                            handler.handle(mapper.readValue(record.value(), eventType));
                            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)));
                        } catch (Exception error) {
                            LOG.log(Level.WARNING, "Failed to process " + partition + " at offset " + record.offset() + "; retrying", error);
                            // Rewind all uncommitted records from this poll, including other partitions.
                            Set<TopicPartition> assignment = consumer.assignment();
                            Map<TopicPartition, OffsetAndMetadata> committedOffsets = consumer.committed(assignment);
                            for (TopicPartition assigned : assignment) {
                                OffsetAndMetadata committed = committedOffsets.get(assigned);
                                if (committed != null) consumer.seek(assigned, committed.offset());
                                else if (!records.records(assigned).isEmpty()) consumer.seek(assigned, records.records(assigned).getFirst().offset());
                            }
                            Thread.sleep(1000);
                            break;
                        }
                    }
                }
            } catch (WakeupException error) {
                if (running.get()) LOG.log(Level.SEVERE, "Kafka consumer stopped unexpectedly", error);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                LOG.log(Level.SEVERE, "Kafka consumer stopped unexpectedly for " + topic, error);
            } finally {
                consumer.close();
                running.set(false);
                onClose.run();
            }
        }

        @Override public void close() {
            if (running.getAndSet(false)) consumer.wakeup();
            if (Thread.currentThread() != thread) {
                try { thread.join(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            }
        }
    }
