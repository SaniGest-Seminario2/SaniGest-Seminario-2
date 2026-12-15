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
 * Suscripción de {@link RecordHandler}: un hilo dedicado, un {@link Consumer} usado solo desde ese hilo y
 * procesamiento secuencial por partición.
 * <ul>
 *   <li><b>Confirmación:</b> {@code commitSync(offset + 1)} de cada registro justo después de que el handler
 *       termina. Nunca se confirma un offset posterior a un registro sin resolver de la misma partición.</li>
 *   <li><b>Fallos:</b> se hace {@code seek} al registro fallido, se pausa solo su partición y se reanuda tras un
 *       backoff exponencial con jitter ({@code [base/2, base]}). El polling continúa, así que no se rebasa
 *       {@code max.poll.interval.ms} y las demás particiones avanzan. Tras {@code maxImmediateAttempts} fallos
 *       consecutivos se registra la partición como suspendida (SEVERE) y se sigue reintentando con
 *       {@code maxBackoff}: un error transitorio largo no descarta el registro.</li>
 *   <li><b>Arranque:</b> el consumidor se crea dentro del hilo, con reintentos, para que un broker no
 *       disponible no impida arrancar la aplicación.</li>
 *   <li><b>Cierre:</b> deja de pedir registros, termina el registro en curso (y su commit si tuvo éxito) y
 *       cierra el consumidor; {@link #close()} espera como máximo {@code closeTimeout + pollTimeout}.</li>
 * </ul>
 * Los logs solo incluyen topic, partición, offset, intento y la clase de la excepción: nunca el valor del
 * registro ni mensajes de excepción, que podrían contener fragmentos del payload.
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

    /** Estado de reintento de una partición: el offset fallido, sus fallos consecutivos y cuándo reanudar. */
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

    /** {@code true} mientras el hilo del consumidor no haya terminado. */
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
                    Duration delay = backoff(pollFailures);
                    int attempt = pollFailures;
                    LOG.log(Level.WARNING, () -> "Fallo en poll de " + topic + " (intento " + attempt + ", "
                        + error.getClass().getSimpleName() + "); nuevo intento en " + delay.toMillis() + " ms");
                    waitQuietly(delay);
                    continue;
                }
                for (TopicPartition partition : records.partitions()) {
                    for (ConsumerRecord<String, String> record : records.records(partition)) {
                        if (!running || !process(consumer, partition, record)) {
                            break;
                        }
                    }
                }
                resumeDuePartitions(consumer);
            }
        } catch (Throwable error) {
            LOG.log(Level.SEVERE, () -> "El consumidor de " + topic + " se detuvo inesperadamente: "
                + error.getClass().getName());
        } finally {
            running = false;
            if (consumer != null) {
                try {
                    consumer.close(options.closeTimeout());
                } catch (RuntimeException error) {
                    LOG.log(Level.WARNING, () -> "Error al cerrar el consumidor de " + topic + ": "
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
                Duration delay = backoff(attempts);
                int attempt = attempts;
                LOG.log(Level.WARNING, () -> "No se pudo crear el consumidor de " + topic + " (intento " + attempt
                    + ", " + error.getClass().getSimpleName() + "); nuevo intento en " + delay.toMillis() + " ms");
                waitQuietly(delay);
            }
        }
        return null;
    }

    /** @return {@code true} si el registro quedó resuelto y confirmado; {@code false} si la partición se pausó */
    private boolean process(Consumer<String, String> consumer, TopicPartition partition,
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
                // La partición se reasignó: otro consumidor la retomará desde el último offset confirmado.
                LOG.log(Level.WARNING, () -> "Commit no realizado en " + partition + " offset " + record.offset()
                    + ": partición revocada (" + error.getClass().getSimpleName() + ")");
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
        Duration delay = backoff(state.attempts);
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
        String suspended = attempt >= options.maxImmediateAttempts() ? " Partición suspendida;" : "";
        LOG.log(level, () -> "Fallo (" + stage + ") en " + partition + " offset " + record.offset() + ", intento "
            + attempt + ": " + error.getClass().getSimpleName() + "." + suspended + " Reanudación en "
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

    /** {@code min(max, initial * 2^(n-1))} con jitter en {@code [base/2, base]}; mínimo 1 ms. */
    Duration backoff(int attempt) {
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

    /** Sin commits en el rebalanceo: cada registro ya se confirmó al resolverse. Solo se olvida su backoff. */
    private final class Listener implements ConsumerRebalanceListener {
        @Override
        public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            backoffs.keySet().removeAll(partitions);
        }

        @Override
        public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            LOG.log(Level.INFO, () -> "Particiones asignadas de " + topic + ": " + partitions.size());
        }

        @Override
        public void onPartitionsLost(Collection<TopicPartition> partitions) {
            backoffs.keySet().removeAll(partitions);
        }
    }

    /**
     * Deja de pedir registros y espera a que termine el registro en curso. No interrumpe al handler: si no
     * termina en {@code closeTimeout + pollTimeout}, se registra y se devuelve el control sin confirmar nada más.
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
            LOG.log(Level.WARNING, () -> "El consumidor de " + topic + " no terminó dentro del tiempo de cierre");
        }
    }
}
