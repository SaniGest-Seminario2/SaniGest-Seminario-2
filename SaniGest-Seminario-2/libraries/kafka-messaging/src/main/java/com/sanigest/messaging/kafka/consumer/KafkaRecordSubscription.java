package com.sanigest.messaging.kafka.consumer;

import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.RecordHandler;
import com.sanigest.messaging.kafka.contract.Subscription;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;

/**
 * {@link RecordHandler} subscription: one dedicated thread, one {@link Consumer} used only from that thread and
 * sequential processing per partition.
 * <ul>
 *   <li><b>Commit:</b> {@code commitSync(offset + 1)} of each record right after the handler
 *       finishes. An offset later than an unresolved record of the same partition is never committed.</li>
 *   <li><b>Failures:</b> it does a {@code seek} to the failed record, pauses only its partition and resumes
 *   after an
 *       exponential backoff with jitter ({@code [base/2, base]}). Polling goes on, so
 *       {@code max.poll.interval.ms} is not exceeded and the other partitions move forward. After
 *       {@code maxImmediateAttempts} consecutive
 *       failures the partition is logged as suspended (SEVERE) and it keeps retrying with
 *       {@code maxBackoff}: a long transient error does not discard the record.</li>
 *   <li><b>Startup:</b> the consumer is created inside the thread, with retries, so that an unavailable
 *       broker does not prevent the application from starting.</li>
 *   <li><b>Shutdown:</b> it stops requesting records, finishes the record in progress (and its commit if it
 *   succeeded) and
 *       closes the consumer; {@link #close()} waits at most {@code closeTimeout + pollTimeout}.</li>
 * </ul>
 * The logs only include topic, partition, offset, attempt and the exception class: never the record's value or
 * exception messages, which could contain fragments of the payload.
 */
public final class KafkaRecordSubscription implements Subscription, Runnable {

    private static final Logger LOG = Logger.getLogger(KafkaRecordSubscription.class.getName());

    private final String topic;
    private final ConsumerOptions options;
    private final RecordHandler handler;
    private final Supplier<Consumer<String, String>> consumerFactory;
    private final Runnable onClose;
    private final Thread thread;
    private final Object waitLock = new Object();
    private final Map<TopicPartition, Backoff> backoffs = new HashMap<>();
    private volatile boolean running = true;

    /** Retry state of a partition: the failed offset, its consecutive failures and when to resume. */
    private static final class Backoff {
        long offset = -1;
        int attempts;
        long resumeAtNanos;
        boolean paused;
    }

    public KafkaRecordSubscription(String topic, ConsumerOptions options, RecordHandler handler,
                                   Supplier<Consumer<String, String>> consumerFactory, Runnable onClose) {
        this.topic = Objects.requireNonNull(topic, "topic");
        this.options = Objects.requireNonNull(options, "options");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.consumerFactory = Objects.requireNonNull(consumerFactory, "consumerFactory");
        this.onClose = Objects.requireNonNull(onClose, "onClose");
        this.thread = new Thread(this, "kafka-records-" + topic);
        this.thread.setDaemon(true);
    }

    public void start() {
        thread.start();
    }

    /** {@code true} as long as the consumer thread has not finished. */
    public boolean isRunning() {
        return thread.isAlive();
    }

    @Override
    public void run() {
        Consumer<String, String> consumer = null;
        try {
            consumer = createConsumer();
            if (consumer == null) {
                return;
            }
            consumer.subscribe(List.of(topic), new Listener());
            int pollFailures = 0;
            while (running) {
                ConsumerRecords<String, String> records;
                try {
                    records = consumer.poll(options.pollTimeout());
                    pollFailures = 0;
                } catch (KafkaException error) {
                    pollFailures++;
                    Duration delay = backoffDelay(pollFailures);
                    int attempt = pollFailures;
                    LOG.log(Level.WARNING, () -> "Poll failed for " + topic + " (attempt " + attempt + ", "
                        + error.getClass().getSimpleName() + "); retrying in " + delay.toMillis() + " ms");
                    waitQuietly(delay);
                    continue;
                }
                for (TopicPartition partition : records.partitions()) {
                    for (ConsumerRecord<String, String> record : records.records(partition)) {
                        if (!running || !processRecord(consumer, partition, record)) {
                            break;
                        }
                    }
                }
                resumeDuePartitions(consumer);
            }
        } catch (Throwable error) {
            LOG.log(Level.SEVERE, () -> "The consumer of " + topic + " stopped unexpectedly: "
                + error.getClass().getName());
        } finally {
            running = false;
            if (consumer != null) {
                try {
                    consumer.close(options.closeTimeout());
                } catch (RuntimeException error) {
                    LOG.log(Level.WARNING, () -> "Error closing the consumer of " + topic + ": "
                        + error.getClass().getName());
                }
            }
            onClose.run();
        }
    }

    private Consumer<String, String> createConsumer() {
        int attempts = 0;
        while (running) {
            try {
                return consumerFactory.get();
            } catch (KafkaException error) {
                attempts++;
                Duration delay = backoffDelay(attempts);
                int attempt = attempts;
                LOG.log(Level.WARNING, () -> "Could not create the consumer of " + topic + " (attempt " + attempt
                    + ", " + error.getClass().getSimpleName() + "); retrying in " + delay.toMillis() + " ms");
                waitQuietly(delay);
            }
        }
        return null;
    }

    /** @return {@code true} if the record was resolved and committed; {@code false} if the partition was paused */
    private boolean processRecord(Consumer<String, String> consumer, TopicPartition partition,
                            ConsumerRecord<String, String> record) {
        try {
            handler.handle(toIncoming(record));
        } catch (Exception error) {
            if (error instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            retryLater(consumer, partition, record, "handler", error);
            return false;
        }
        try {
            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)));
        } catch (KafkaException error) {
            if (!consumer.assignment().contains(partition)) {
                // The partition was reassigned: another consumer will pick it up from the last committed offset.
                LOG.log(Level.WARNING, () -> "Commit not made on " + partition + " offset " + record.offset()
                    + ": partition revoked (" + error.getClass().getSimpleName() + ")");
                backoffs.remove(partition);
                return false;
            }
            retryLater(consumer, partition, record, "commit", error);
            return false;
        }
        backoffs.remove(partition);
        return true;
    }

    private void retryLater(Consumer<String, String> consumer, TopicPartition partition,
                            ConsumerRecord<String, String> record, String stage, Exception error) {
        Backoff state = backoffs.computeIfAbsent(partition, ignored -> new Backoff());
        if (state.offset != record.offset()) {
            state.offset = record.offset();
            state.attempts = 0;
        }
        state.attempts++;
        Duration delay = backoffDelay(state.attempts);
        state.resumeAtNanos = System.nanoTime() + delay.toNanos();
        if (consumer.assignment().contains(partition)) {
            consumer.seek(partition, record.offset());
            consumer.pause(Set.of(partition));
            state.paused = true;
        }
        int attempt = state.attempts;
        Level level = attempt < options.maxImmediateAttempts() ? Level.WARNING : Level.SEVERE;
        if (level == Level.SEVERE && attempt != options.maxImmediateAttempts() && attempt % 10 != 0) {
            level = Level.WARNING;
        }
        String suspended = attempt >= options.maxImmediateAttempts() ? " Partition suspended;" : "";
        LOG.log(level, () -> "Failure (" + stage + ") on " + partition + " offset " + record.offset() + ", attempt "
            + attempt + ": " + error.getClass().getSimpleName() + "." + suspended + " Resuming in "
            + delay.toMillis() + " ms");
    }

    private void resumeDuePartitions(Consumer<String, String> consumer) {
        long now = System.nanoTime();
        Set<TopicPartition> assignment = consumer.assignment();
        backoffs.forEach((partition, state) -> {
            if (state.paused && now - state.resumeAtNanos >= 0 && assignment.contains(partition)) {
                consumer.resume(Set.of(partition));
                state.paused = false;
            }
        });
    }

    /** {@code min(max, initial * 2^(n-1))} with jitter in {@code [base/2, base]}; at least 1 ms. */
    Duration backoffDelay(int attempt) {
        long initial = options.initialBackoff().toMillis();
        long max = options.maxBackoff().toMillis();
        int exponent = Math.min(Math.max(attempt - 1, 0), 30);
        long base = initial > (max >> exponent) ? max : Math.min(max, initial << exponent);
        long half = base / 2;
        long jittered = half + (long) (ThreadLocalRandom.current().nextDouble() * (base - half + 1));
        return Duration.ofMillis(Math.max(1, Math.min(base, jittered)));
    }

    private void waitQuietly(Duration delay) {
        long deadline = System.nanoTime() + delay.toNanos();
        synchronized (waitLock) {
            while (running) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return;
                }
                try {
                    waitLock.wait(Math.max(1, remaining / 1_000_000));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    running = false;
                    return;
                }
            }
        }
    }

    private static IncomingRecord toIncoming(ConsumerRecord<String, String> record) {
        Map<String, String> headers = new HashMap<>();
        for (Header header : record.headers()) {
            if (header.value() != null) {
                headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8));
            }
        }
        return new IncomingRecord(record.topic(), record.partition(), record.offset(), record.key(), record.value(),
            Instant.ofEpochMilli(record.timestamp()), headers);
    }

    /** No commits on rebalance: each record was already committed when resolved. Only its backoff is forgotten. */
    private final class Listener implements ConsumerRebalanceListener {
        @Override
        public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            backoffs.keySet().removeAll(partitions);
        }

        @Override
        public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            LOG.log(Level.INFO, () -> "Partitions assigned for " + topic + ": " + partitions.size());
        }

        @Override
        public void onPartitionsLost(Collection<TopicPartition> partitions) {
            backoffs.keySet().removeAll(partitions);
        }
    }

    /**
     * Stops requesting records and waits for the record in progress to finish. It does not interrupt the handler:
     * if it does not finish within {@code closeTimeout + pollTimeout}, that is logged and control returns without
     * committing anything else.
     */
    @Override
    public void close() {
        running = false;
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
        if (Thread.currentThread() == thread || !thread.isAlive()) {
            return;
        }
        try {
            thread.join(options.closeTimeout().plus(options.pollTimeout()).toMillis());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        if (thread.isAlive()) {
            LOG.log(Level.WARNING, () -> "The consumer of " + topic + " did not finish within the shutdown time");
        }
    }
}
