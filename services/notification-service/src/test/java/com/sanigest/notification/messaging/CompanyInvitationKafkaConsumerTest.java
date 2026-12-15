package com.sanigest.notification.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

import com.sanigest.messaging.kafka.consumer.KafkaRecordSubscription;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.service.RejectedMessageService;

/**
 * Consumidor con {@link InboxEventService} y cuarentena simulados. Los casos de confirmación de offsets usan la
 * suscripción real de kafka-messaging sobre un {@link MockConsumer}.
 */
@ExtendWith(OutputCaptureExtension.class)
class CompanyInvitationKafkaConsumerTest {

    static final String TOPIC = "company.invitation.delivery.v1";
    static final TopicPartition P0 = new TopicPartition(TOPIC, 0);
    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final ConsumerOptions FAST = new ConsumerOptions(Duration.ofMillis(20), Duration.ofMillis(30),
        Duration.ofMillis(100), 3, Duration.ofSeconds(2));

    private final MessagingService messaging = mock(MessagingService.class);
    private final InboxEventService inbox = mock(InboxEventService.class);
    private final RejectedMessageService quarantine = mock(RejectedMessageService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final CompanyInvitationKafkaConsumer consumer;
    private final InvitationEventFixtures.Fixture fixture = InvitationEventFixtures.valid(NOW.minusSeconds(60));
    private KafkaRecordSubscription subscription;

    CompanyInvitationKafkaConsumerTest() {
        when(inbox.supports("company.invitation.created", 1)).thenReturn(true);
        consumer = new CompanyInvitationKafkaConsumer(messaging, new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES),
            inbox, quarantine, new InboxMetrics(registry), TOPIC, FAST, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        if (subscription != null) subscription.close();
    }

    private static IncomingRecord record(long offset, String value) {
        return new IncomingRecord(TOPIC, 2, offset, "key", value, NOW.minusSeconds(1), Map.of());
    }

    private double count(String name) {
        return registry.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
    }

    // ---------- Contrato del handler: devolver = resuelto de forma durable; lanzar = sin commit ----------

    // 1, 12
    @Test
    void processedEventReturnsNormallyAndPreservesKafkaMetadata() {
        when(inbox.process(any(), any())).thenReturn(InboxProcessingResult.PROCESSED);

        assertDoesNotThrow(() -> consumer.onRecord(record(7, fixture.json())));

        var event = ArgumentCaptor.forClass(ValidatedEvent.class);
        var metadata = ArgumentCaptor.forClass(KafkaRecordMetadata.class);
        verify(inbox).process(event.capture(), metadata.capture());
        assertEquals(fixture.eventId(), event.getValue().eventId());
        var m = metadata.getValue();
        assertEquals(CompanyInvitationKafkaConsumer.CONSUMER_NAME, m.consumerName());
        assertEquals(TOPIC, m.topic());
        assertEquals(2, m.partition());
        assertEquals(7, m.offset());
        assertEquals(NOW.minusSeconds(1), m.recordTimestamp());
        assertEquals(NOW, m.receivedAt());
        assertEquals(64, m.payloadSha256().length());
        assertTrue(m.payloadBytes() > 0);
        assertEquals(1, count("sanigest.inbox.events.processed"));
        verifyNoInteractions(quarantine);
    }

    // 2
    @Test
    void duplicateReturnsNormally() {
        when(inbox.process(any(), any())).thenReturn(InboxProcessingResult.DUPLICATE);
        assertDoesNotThrow(() -> consumer.onRecord(record(8, fixture.json())));
        assertEquals(1, count("sanigest.inbox.events.duplicate"));
    }

    // 3, 14
    @Test
    void postgresFailurePropagatesEveryTimeAndIsNeverQuarantined() {
        when(inbox.process(any(), any())).thenThrow(new CannotCreateTransactionException("db down"));
        for (int i = 0; i < 5; i++) {
            assertThrows(CannotCreateTransactionException.class, () -> consumer.onRecord(record(9, fixture.json())));
        }
        verifyNoInteractions(quarantine);
        assertEquals(5, count("sanigest.inbox.processing.failure"));
        assertEquals(0, count("sanigest.inbox.events.rejected"));
    }

    // 6, 7
    @Test
    void invalidJsonWithoutEventIdIsQuarantinedDurablyThenAcknowledged() {
        assertDoesNotThrow(() -> consumer.onRecord(record(10, "{no es json")));
        var metadata = ArgumentCaptor.forClass(KafkaRecordMetadata.class);
        verify(quarantine).quarantine(metadata.capture(), eq("MALFORMED_JSON"), isNull(), isNull());
        assertEquals(10, metadata.getValue().offset());
        verify(inbox, never()).process(any(), any());
        assertEquals(1, count("sanigest.inbox.events.rejected"));
    }

    @Test
    void unsupportedTypeIsQuarantinedWithEventId() {
        String json = InvitationEventFixtures.mutate(fixture.json(), r -> r.put("eventType", "company.other"));
        consumer.onRecord(record(11, json));
        verify(quarantine).quarantine(any(), eq("UNSUPPORTED_EVENT_TYPE"), eq(fixture.eventId()), isNull());
    }

    @Test
    void identifiableInvalidEventIsRegisteredAsInboxRejected() {
        when(inbox.reject(any(), any(), any())).thenReturn(InboxProcessingResult.REJECTED);
        String json = InvitationEventFixtures.mutate(fixture.json(), r -> InvitationEventFixtures.data(r).put("role", "OWNER"));
        consumer.onRecord(record(12, json));
        var identified = ArgumentCaptor.forClass(InvalidEventException.Identified.class);
        verify(inbox).reject(identified.capture(), eq("ROLE_NOT_INVITABLE"), any());
        assertEquals(fixture.eventId(), identified.getValue().eventId());
        verify(inbox, never()).process(any(), any());
    }

    // 8
    @Test
    void fingerprintConflictIsAcknowledgedAfterInboxRegistersIt() {
        when(inbox.process(any(), any())).thenReturn(InboxProcessingResult.CONFLICT);
        assertDoesNotThrow(() -> consumer.onRecord(record(13, fixture.json())));
        assertEquals(1, count("sanigest.inbox.events.conflict"));
    }

    @Test
    void deterministicConstraintViolationIsQuarantined() {
        when(inbox.process(any(), any())).thenThrow(new DataIntegrityViolationException("x"));
        assertDoesNotThrow(() -> consumer.onRecord(record(14, fixture.json())));
        verify(quarantine).quarantine(any(), eq("PERSISTENCE_REJECTED"), eq(fixture.eventId()), any());
    }

    // 9
    @Test
    void quarantineFailureIsNotAcknowledged() {
        when(quarantine.quarantine(any(), any(), any(), any())).thenThrow(new CannotCreateTransactionException("db"));
        assertThrows(CannotCreateTransactionException.class, () -> consumer.onRecord(record(15, "{")));
        when(inbox.reject(any(), any(), any())).thenThrow(new CannotCreateTransactionException("db"));
        String owner = InvitationEventFixtures.mutate(fixture.json(), r -> InvitationEventFixtures.data(r).put("role", "OWNER"));
        assertThrows(CannotCreateTransactionException.class, () -> consumer.onRecord(record(16, owner)));
    }

    // 13
    @Test
    void logsContainNoSensitiveData(CapturedOutput output) {
        when(inbox.reject(any(), any(), any())).thenReturn(InboxProcessingResult.REJECTED);
        when(inbox.process(any(), any())).thenReturn(InboxProcessingResult.PROCESSED)
            .thenThrow(new CannotCreateTransactionException("password=secret ana@example.com"));
        consumer.onRecord(record(17, fixture.json()));
        assertThrows(CannotCreateTransactionException.class, () -> consumer.onRecord(record(18, fixture.json())));
        consumer.onRecord(record(19, InvitationEventFixtures.mutate(fixture.json(),
            r -> InvitationEventFixtures.data(r).put("recipientEmail", "mal formado@example.com"))));
        consumer.onRecord(record(20, "{\"eventId\":\"x\",\"secret\":\"ana@example.com\"}"));

        String logs = output.getAll();
        assertTrue(logs.contains(fixture.eventId().toString()), "los logs sí incluyen el eventId");
        for (String sensitive : List.of("ana@example.com", "mal formado", fixture.event().protectedToken().ciphertext(),
                                        fixture.event().protectedToken().nonce(), fixture.rawToken(), "password=secret",
                                        "Comercial del Caribe")) {
            assertFalse(logs.contains(sensitive), "dato sensible en logs: " + sensitive.substring(0, Math.min(8, sensitive.length())));
        }
    }

    // ---------- Ciclo de vida ----------

    // 11
    @Test
    void lifecycleSubscribesOnceAndStopsByClosingTheSubscription() {
        var sub = mock(Subscription.class);
        when(messaging.subscribeRecords(eq(TOPIC), eq(FAST), any())).thenReturn(sub);
        consumer.start();
        consumer.start();
        assertTrue(consumer.isRunning());
        verify(messaging, times(1)).subscribeRecords(eq(TOPIC), eq(FAST), any());
        consumer.stop();
        verify(sub).close();
        assertFalse(consumer.isRunning());
    }

    @Test
    void refusesToStartWithoutHandlerForTheContract() {
        var noHandler = mock(InboxEventService.class);
        assertThrows(IllegalStateException.class, () -> new CompanyInvitationKafkaConsumer(messaging,
            new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES), noHandler, quarantine,
            new InboxMetrics(registry), TOPIC, FAST, Clock.systemUTC()));
    }

    // ---------- Confirmación real de offsets (kafka-messaging + MockConsumer) ----------

    /** MockConsumer que registra cada commit y, en el momento del commit, si la transacción ya había terminado. */
    static final class RecordingConsumer extends MockConsumer<String, String> {
        final List<Long> commits = new CopyOnWriteArrayList<>();
        volatile boolean transactionFinished;
        final List<Boolean> committedAfterTransaction = new CopyOnWriteArrayList<>();

        RecordingConsumer() {
            super(OffsetResetStrategy.EARLIEST);
        }

        @Override
        public synchronized void commitSync(Map<TopicPartition, OffsetAndMetadata> offsets) {
            committedAfterTransaction.add(transactionFinished);
            super.commitSync(offsets);
            offsets.values().forEach(o -> commits.add(o.offset()));
        }
    }

    private RecordingConsumer startReal() {
        var mock = new RecordingConsumer();
        subscription = new KafkaRecordSubscription(TOPIC, FAST, consumer::onRecord, () -> mock, () -> {});
        mock.schedulePollTask(() -> {
            mock.rebalance(List.of(P0));
            mock.updateBeginningOffsets(Map.of(P0, 0L));
        });
        subscription.start();
        return mock;
    }

    private static void batch(RecordingConsumer mock, String... values) {
        mock.schedulePollTask(() -> {
            for (int i = 0; i < values.length; i++) {
                mock.addRecord(new ConsumerRecord<>(TOPIC, 0, i, "k", values[i]));
            }
        });
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("condición no alcanzada");
            Thread.sleep(5);
        }
    }

    // 1, 4
    @Test
    void offsetIsCommittedOnlyAfterTheTransactionReturns() throws Exception {
        var mock = startReal();
        when(inbox.process(any(), any())).thenAnswer(inv -> {
            assertTrue(mock.commits.isEmpty(), "sin commit antes de terminar la transacción");
            Thread.sleep(30);
            mock.transactionFinished = true;
            return InboxProcessingResult.PROCESSED;
        });
        batch(mock, fixture.json());
        await(() -> mock.commits.equals(List.of(1L)));
        assertEquals(List.of(true), mock.committedAfterTransaction);
    }

    // 5
    @Test
    void recoverableErrorIsRetriedAndCommittedAfterRecovery() throws Exception {
        var mock = startReal();
        var calls = new AtomicInteger();
        when(inbox.process(any(), any())).thenAnswer(inv -> {
            if (calls.incrementAndGet() < 3) throw new CannotCreateTransactionException("db");
            return InboxProcessingResult.PROCESSED;
        });
        for (int i = 0; i < 3; i++) {
            batch(mock, fixture.json());
            int expected = i + 1;
            await(() -> calls.get() >= expected);
        }
        await(() -> mock.commits.equals(List.of(1L)));
        assertEquals(3, calls.get());
        verifyNoInteractions(quarantine);
    }

    // 6 (durabilidad antes del commit), 15
    @Test
    void invalidMessageIsCommittedOnlyAfterQuarantineAndLaterOffsetWaitsForEarlierOne() throws Exception {
        var mock = startReal();
        var quarantineCalls = new AtomicInteger();
        when(quarantine.quarantine(any(), any(), any(), any())).thenAnswer(inv -> {
            if (quarantineCalls.incrementAndGet() == 1) throw new CannotCreateTransactionException("db");
            assertTrue(mock.commits.isEmpty(), "sin commit antes de la cuarentena");
            return true;
        });
        when(inbox.process(any(), any())).thenReturn(InboxProcessingResult.PROCESSED);

        batch(mock, "{invalido", fixture.json());
        await(() -> quarantineCalls.get() == 1);
        Thread.sleep(100);
        assertTrue(mock.commits.isEmpty(), "el offset 1 no se confirma mientras el 0 está pendiente");
        verify(inbox, never()).process(any(), any());

        batch(mock, "{invalido", fixture.json());
        await(() -> mock.commits.equals(List.of(1L, 2L)));
    }
}
