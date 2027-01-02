package com.sanigest.messaging.kafka.consumer;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** {@link KafkaRecordSubscription} with {@link MockConsumer}: commits, per-partition backoff, startup and shutdown. */
class KafkaRecordSubscriptionTest {

    static final String TOPIC = "test.topic";
    static final TopicPartition P0 = new TopicPartition(TOPIC, 0);
    static final TopicPartition P1 = new TopicPartition(TOPIC, 1);
    static final ConsumerOptions FAST = new ConsumerOptions(Duration.ofMillis(20), Duration.ofMillis(50),
        Duration.ofMillis(200), 3, Duration.ofSeconds(2));

    private final MockConsumer<String, String> consumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    private KafkaRecordSubscription subscription;

    @AfterEach
    void tearDown() {
        if (subscription != null) subscription.close();
    }

    private void start(com.sanigest.messaging.kafka.contract.RecordHandler handler) {
        subscription = new KafkaRecordSubscription(TOPIC, FAST, handler, () -> consumer, () -> {});
        consumer.schedulePollTask(() -> {
            consumer.rebalance(List.of(P0, P1));
            consumer.updateBeginningOffsets(Map.of(P0, 0L, P1, 0L));
        });
        subscription.start();
    }

    private void add(TopicPartition topicPartition, long offset, String value) {
        var headers = new RecordHeaders();
        headers.add("event-id", ("id-" + offset).getBytes(StandardCharsets.UTF_8));
        consumer.schedulePollTask(() ->
            consumer.addRecord(new ConsumerRecord<>(TOPIC, topicPartition.partition(), offset,
            1_700_000_000_000L, TimestampType.CREATE_TIME, -1, -1, "key-" + offset, value, headers, Optional.empty())));
    }

    private Long committed(TopicPartition topicPartition) {
        OffsetAndMetadata offset;
        synchronized (consumer) {
            offset = consumer.committed(Set.of(topicPartition)).get(topicPartition);
        }
        return offset == null ? null : offset.offset();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("condition not reached");
            Thread.sleep(5);
        }
    }

    @Test
    void commitsNextOffsetAfterSuccessAndPreservesMetadata() throws Exception {
        var received = new CopyOnWriteArrayList<IncomingRecord>();
        start(received::add);
        add(P0, 0, "{\"a\":1}");
        add(P0, 1, "{\"a\":2}");

        await(() -> Long.valueOf(2).equals(committed(P0)));
        var first = received.getFirst();
        assertEquals(TOPIC, first.topic());
        assertEquals(0, first.partition());
        assertEquals(0, first.offset());
        assertEquals("key-0", first.key());
        assertEquals("{\"a\":1}", first.value());
        assertEquals("id-0", first.header("event-id"));
        assertEquals(1_700_000_000_000L, first.timestamp().toEpochMilli());
        assertFalse(first.toString().contains("{\"a\":1}"), "toString without a value");
    }

    @Test
    void failedRecordIsNotCommittedAndIsRetriedAfterBackoff() throws Exception {
        var calls = new AtomicInteger();
        var failedOnce = new CountDownLatch(1);
        start(record -> {
            if (calls.incrementAndGet() == 1) {
                failedOnce.countDown();
                throw new IllegalStateException("transient");
            }
        });
        add(P0, 0, "v");
        assertTrue(failedOnce.await(5, TimeUnit.SECONDS));
        assertNull(committed(P0), "no commit after the failure");

        add(P0, 0, "v"); // redelivery of the same offset after the seek
        await(() -> Long.valueOf(1).equals(committed(P0)));
        assertEquals(2, calls.get());
    }

    @Test
    void doesNotCommitLaterOffsetWhileEarlierRecordIsPending() throws Exception {
        var seen = new CopyOnWriteArrayList<Long>();
        var fail = new AtomicBoolean(true);
        start(record -> {
            seen.add(record.offset());
            if (record.offset() == 0 && fail.get()) throw new IllegalStateException("x");
        });
        addBatch(P0, "a", "b"); // same batch: offsets 0 and 1
        await(() -> !seen.isEmpty());
        Thread.sleep(150);
        assertEquals(List.of(0L), seen, "offset 1 of the same batch is not processed after the failure of 0");
        assertNull(committed(P0));

        fail.set(false);
        addBatch(P0, "a", "b"); // redelivery from offset 0 after the seek
        await(() -> Long.valueOf(2).equals(committed(P0)));
        assertEquals(List.of(0L, 0L, 1L), seen);
    }

    private void addBatch(TopicPartition topicPartition, String... values) {
        consumer.schedulePollTask(() -> {
            for (int i = 0; i < values.length; i++) {
                consumer.addRecord(new ConsumerRecord<>(TOPIC, topicPartition.partition(), i, "k", values[i]));
            }
        });
    }

    @Test
    void failingPartitionDoesNotBlockOtherPartitions() throws Exception {
        start(record -> {
            if (record.partition() == 0) throw new IllegalStateException("x");
        });
        add(P0, 0, "a");
        add(P1, 0, "b");
        add(P1, 1, "c");
        await(() -> Long.valueOf(2).equals(committed(P1)));
        assertNull(committed(P0));
    }

    @Test
    void commitFailureLeavesRecordForRedelivery() throws Exception {
        var failNextCommit = new AtomicBoolean(true);
        var failing = new MockConsumer<String, String>(OffsetResetStrategy.EARLIEST) {
            @Override
            public synchronized void commitSync(Map<TopicPartition, OffsetAndMetadata> offsets) {
                if (failNextCommit.getAndSet(false)) throw new KafkaException("commit");
                super.commitSync(offsets);
            }
        };
        var calls = new AtomicInteger();
        subscription = new KafkaRecordSubscription(TOPIC, FAST, record -> calls.incrementAndGet(), () -> failing, () -> {});
        failing.schedulePollTask(() -> {
            failing.rebalance(List.of(P0));
            failing.updateBeginningOffsets(Map.of(P0, 0L));
        });
        subscription.start();
        failing.schedulePollTask(() -> failing.addRecord(new ConsumerRecord<>(TOPIC, 0, 0, "k", "v")));
        await(() -> calls.get() == 1);
        Thread.sleep(100);
        synchronized (failing) {
            assertNull(failing.committed(Set.of(P0)).get(P0));
        }
        failing.schedulePollTask(() -> failing.addRecord(new ConsumerRecord<>(TOPIC, 0, 0, "k", "v")));
        await(() -> {
            synchronized (failing) {
                var offsetAndMetadata = failing.committed(Set.of(P0)).get(P0);
                return offsetAndMetadata != null && offsetAndMetadata.offset() == 1;
            }
        });
        assertEquals(2, calls.get(), "the handler must be idempotent: it is invoked again");
    }

    @Test
    void retriesConsumerCreationUntilBrokerIsAvailable() throws Exception {
        var attempts = new AtomicInteger();
        var received = new CountDownLatch(1);
        subscription = new KafkaRecordSubscription(TOPIC, FAST, record -> received.countDown(), () -> {
            if (attempts.incrementAndGet() < 3) throw new KafkaException("no DNS");
            return consumer;
        }, () -> {});
        consumer.schedulePollTask(() -> {
            consumer.rebalance(List.of(P0));
            consumer.updateBeginningOffsets(Map.of(P0, 0L));
        });
        subscription.start();
        add(P0, 0, "v");
        assertTrue(received.await(5, TimeUnit.SECONDS));
        assertEquals(3, attempts.get());
    }

    @Test
    void closeWaitsForRecordInProgressAndClosesConsumer() throws Exception {
        var inHandler = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closed = new AtomicBoolean();
        var commits = new CopyOnWriteArrayList<Long>();
        var recording = new MockConsumer<String, String>(OffsetResetStrategy.EARLIEST) {
            @Override
            public synchronized void commitSync(Map<TopicPartition, OffsetAndMetadata> offsets) {
                super.commitSync(offsets);
                offsets.values().forEach(offset -> commits.add(offset.offset()));
            }
        };
        subscription = new KafkaRecordSubscription(TOPIC, FAST, record -> {
            inHandler.countDown();
            release.await();
        }, () -> recording, () -> closed.set(true));
        recording.schedulePollTask(() -> {
            recording.rebalance(List.of(P0));
            recording.updateBeginningOffsets(Map.of(P0, 0L));
        });
        subscription.start();
        recording.schedulePollTask(() -> recording.addRecord(new ConsumerRecord<>(TOPIC, 0, 0, "k", "v")));
        assertTrue(inHandler.await(5, TimeUnit.SECONDS));

        var closer = new Thread(subscription::close);
        closer.start();
        Thread.sleep(50);
        assertTrue(closer.isAlive(), "close waits for the record in progress");
        release.countDown();
        closer.join(5000);
        assertFalse(closer.isAlive());
        assertFalse(subscription.isRunning());
        assertTrue(closed.get());
        assertTrue(recording.closed());
        assertEquals(List.of(1L), commits, "the finished record is committed before closing");
    }

    @Test
    void closeIsBoundedWhenHandlerHangs() throws Exception {
        var inHandler = new CountDownLatch(1);
        var options = new ConsumerOptions(Duration.ofMillis(20), Duration.ofMillis(50), Duration.ofMillis(200), 3,
            Duration.ofMillis(200));
        subscription = new KafkaRecordSubscription(TOPIC, options, record -> {
            inHandler.countDown();
            Thread.sleep(10_000);
        }, () -> consumer, () -> {});
        consumer.schedulePollTask(() -> {
            consumer.rebalance(List.of(P0));
            consumer.updateBeginningOffsets(Map.of(P0, 0L));
        });
        subscription.start();
        add(P0, 0, "v");
        assertTrue(inHandler.await(5, TimeUnit.SECONDS));
        long start = System.nanoTime();
        subscription.close();
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 2000, "bounded close");
        subscription = null;
    }

    @Test
    void backoffGrowsExponentiallyWithJitterAndIsCapped() {
        try (var kafkaRecordSubscription = new KafkaRecordSubscription(TOPIC,
            new ConsumerOptions(Duration.ofMillis(10), Duration.ofSeconds(1),
            Duration.ofSeconds(30), 3, Duration.ofSeconds(1)), record -> {}, () -> consumer, () -> {})) {
            for (int i = 0; i < 50; i++) {
                long first = kafkaRecordSubscription.backoffDelay(1).toMillis();
                assertTrue(first >= 500 && first <= 1000, "attempt 1: " + first);
                long third = kafkaRecordSubscription.backoffDelay(3).toMillis();
                assertTrue(third >= 2000 && third <= 4000, "attempt 3: " + third);
                long capped = kafkaRecordSubscription.backoffDelay(100).toMillis();
                assertTrue(capped >= 15_000 && capped <= 30_000, "cap: " + capped);
            }
        }
    }

    @Test
    void consumerOnlyServiceRejectsPublishingAndDefaultMethodIsUnsupported() {
        try (var messaging = KafkaMessagingService.forConsumers("localhost:1", "g", new Properties())) {
            var error = assertThrows(ExecutionException.class,
                () -> messaging.publishSerialized("t", "k", "id", "{}").toCompletableFuture().get());
            assertInstanceOf(IllegalStateException.class, error.getCause());
        }
        try (MessagingService other = new MessagingService() {
            public java.util.concurrent.CompletionStage<Void> publish(String topic,
                com.sanigest.messaging.kafka.contract.DomainEvent domainEvent) {
                return null;
            }
            public java.util.concurrent.CompletionStage<Void> publish(String topic, String key,
                com.sanigest.messaging.kafka.contract.DomainEvent domainEvent) {
                return null;
            }
            public java.util.concurrent.CompletionStage<Void> publishSerialized(String topic, String key,
                String eventId, String payload) {
                return null;
            }
            public <T extends com.sanigest.messaging.kafka.contract.DomainEvent> com.sanigest.messaging.kafka.contract.Subscription subscribe(String topic, Class<T> eventType, com.sanigest.messaging.kafka.contract.EventHandler<T> eventHandler) {
                return null;
            }
            public void close() {}
        }) {
            assertThrows(UnsupportedOperationException.class,
                () -> other.subscribeRecords("t", FAST, incomingRecord -> {}));
        }
    }

    @Test
    void optionsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> new ConsumerOptions(Duration.ZERO, Duration.ofSeconds(1),
            Duration.ofSeconds(2), 1, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ConsumerOptions(Duration.ofMillis(1), Duration.ofSeconds(5),
            Duration.ofSeconds(2), 1, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ConsumerOptions(Duration.ofMillis(1), Duration.ofSeconds(1),
            Duration.ofSeconds(2), 0, Duration.ofSeconds(1)));
    }
}
