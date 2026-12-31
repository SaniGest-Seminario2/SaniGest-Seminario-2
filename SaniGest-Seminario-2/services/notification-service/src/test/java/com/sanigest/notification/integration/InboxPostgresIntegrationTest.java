package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.exceptions.InboxErrors;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.entity.InboxEvent;
import com.sanigest.notification.repository.InboxEventRepository;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.enums.InboxStatus;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.repository.RejectedKafkaMessageRepository;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.support.InvitationEventFixtures;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inbox Pattern against a real PostgreSQL (§38, TC-01…TC-09). The Kafka consumer is disabled in the test
 * profile: the same path the consumer uses is exercised ({@link EventValidator} → {@link InboxEventService}).
 * The failures are injected with repository spies; there are no test endpoints.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class InboxPostgresIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final String TOPIC = "company.invitation.delivery.v1";
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final AtomicLong OFFSETS = new AtomicLong();

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired InboxEventRepository inboxEvents;
    @Autowired RejectedKafkaMessageRepository rejected;
    @MockitoSpyBean NotificationRepository notifications;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @MockitoSpyBean NotificationPayloadRepository payloads;

    private final ExecutorService pool = Executors.newFixedThreadPool(10);

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications");
        reset(payloads);
        reset(notifications);
    }

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private KafkaRecordMetadata metadata(String json, int partition) {
        return new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.CONSUMER_NAME, TOPIC, partition,
            OFFSETS.incrementAndGet(), now(), now(), EventFingerprint.sha256Hex(json),
            json.getBytes(StandardCharsets.UTF_8).length);
    }

    /** The same thing the consumer does with a valid record. */
    private InboxProcessingResult deliver(String json, int partition) {
        return inbox.process(validator.validate(json, null), metadata(json, partition));
    }

    private InboxProcessingResult deliver(String json) {
        return deliver(json, 0);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private void assertCounts(int inboxRows, int notificationRows, int payloadRows, int rejectedRows) {
        assertEquals(inboxRows, count("inbox_events"), "inbox_events");
        assertEquals(notificationRows, count("notifications"), "notifications");
        assertEquals(payloadRows, count("notification_payloads"), "notification_payloads");
        assertEquals(rejectedRows, count("rejected_kafka_messages"), "rejected_kafka_messages");
    }

    private InvitationEventFixtures.Fixture fresh() {
        return InvitationEventFixtures.valid(now().minusSeconds(60));
    }

    // TC-01
    @Test
    void tc01ValidEventCreatesInboxNotificationAndPayloadPreservingEncryptedMaterial() {
        var f = fresh();
        assertEquals(InboxProcessingResult.PROCESSED, deliver(f.json(), 3));
        assertCounts(1, 1, 1, 0);

        InboxEvent row = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId())
            .orElseThrow();
        assertEquals(InboxStatus.PROCESSED, row.getStatus());
        assertNotNull(row.getProcessedAt());
        assertNull(row.getLastErrorCode());
        assertEquals("company.invitation.created", row.getEventType());
        assertEquals(1, row.getEventVersion());
        assertEquals("company-service", row.getSourceService());
        assertEquals("COMPANY_INVITATION", row.getAggregateType());
        assertEquals(f.invitationId().toString(), row.getAggregateId());
        assertEquals(TOPIC, row.getTopic());
        assertEquals(3, row.getPartitionNumber());
        assertTrue(row.getPayloadFingerprint().matches("[0-9a-f]{64}"));

        var n = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(f.eventId()).getFirst();
        assertEquals(NotificationStatus.PENDING, n.getStatus());
        assertEquals("ana@example.com", n.getRecipient());
        assertEquals(42L, n.getCompanyId());
        assertEquals(f.invitationId().toString(), n.getReferenceId());
        assertEquals(f.event().data().expiresAt(), n.getExpiresAt());

        NotificationPayload p = payloads.findById(n.getId()).orElseThrow();
        assertEquals(NotificationPayload.CURRENT_VERSION, p.getPayloadVersion());
        JsonNode template = JSON.readTree(p.getTemplateData());
        assertEquals("Comercial del Caribe", template.get("companyName").asString());
        assertEquals("CASHIER", template.get("role").asString());
        assertFalse(template.has("invitedBy"), "without invitedBy");

        // The encrypted material is kept unchanged: with the TEST ONLY key the dummy token is recovered.
        JsonNode protectedData = JSON.readTree(p.getProtectedData());
        JsonNode t = protectedData.get("token");
        var original = f.event().protectedToken();
        assertEquals(original.nonce(), t.get("nonce").asString());
        assertEquals(original.ciphertext(), t.get("ciphertext").asString());
        JsonNode aad = protectedData.get("aad");
        var context = new InvitationEncryptionContext(UUID.fromString(aad.get("eventId").asString()),
            UUID.fromString(aad.get("invitationId").asString()), aad.get("companyId").asLong(),
            aad.get("recipientEmail").asString(), aad.get("eventType").asString(), aad.get("eventVersion").asInt(),
            aad.get("role").asString(), Instant.parse(aad.get("expiresAt").asString()));
        var token = new EncryptedInvitationToken(t.get("algorithm").asString(), t.get("keyId").asString(),
            t.get("nonce").asString(), t.get("ciphertext").asString());
        assertEquals(f.rawToken(), InvitationTokenCipher.decrypt(InvitationEventFixtures.TEST_KEY, token, context));

        // No table contains the token in clear text.
        for (String table : List.of("inbox_events", "notifications", "notification_payloads", "rejected_kafka_messages")) {
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table + " t WHERE t::text LIKE ?",
                Integer.class, "%" + f.rawToken() + "%"), table);
        }
    }

    // TC-02
    @Test
    void tc02RedeliveryOnOtherCoordinatesIsDuplicateWithoutNewRows() {
        var f = fresh();
        assertEquals(InboxProcessingResult.PROCESSED, deliver(f.json(), 0));
        var first = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();
        for (int i = 0; i < 3; i++) {
            assertEquals(InboxProcessingResult.DUPLICATE, deliver(f.json(), 1 + i));
        }
        assertCounts(1, 1, 1, 0);
        var after = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();
        assertEquals(first.getKafkaOffset(), after.getKafkaOffset(), "the original coordinates are kept");
        assertEquals(first.getVersion(), after.getVersion(), "the duplicate does not modify the row");
    }

    // TC-03
    @Test
    void tc03DuplicateAfterNotificationChangedDoesNotRecreateOrResetIt() {
        var f = fresh();
        deliver(f.json());
        tx.executeWithoutResult(s -> {
            var n = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(f.eventId()).getFirst();
            n.cancel(now());
            notifications.saveAndFlush(n);
        });

        var before = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(f.eventId()).getFirst();

        assertEquals(InboxProcessingResult.DUPLICATE, deliver(f.json()));
        assertCounts(1, 1, 1, 0);
        var after = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(f.eventId()).getFirst();
        assertEquals(NotificationStatus.CANCELLED, after.getStatus());
        assertEquals(before.getAttempts(), after.getAttempts());
        assertEquals(before.getNextAttemptAt(), after.getNextAttemptAt());
        assertEquals(before.getUpdatedAt(), after.getUpdatedAt());
        assertEquals(before.getVersion(), after.getVersion(), "the row is not touched");
    }

    // TC-04a: real race of N transactions with the same eventId.
    @Test
    void tc04ConcurrentDeliveriesProduceExactlyOneNotification() throws Exception {
        var f = fresh();
        var event = validator.validate(f.json(), null);
        int threads = 8;
        var start = new CountDownLatch(1);
        List<Future<InboxProcessingResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int partition = i;
            futures.add(pool.submit(() -> {
                start.await();
                return inbox.process(event, metadata(f.json(), partition));
            }));
        }
        start.countDown();
        List<InboxProcessingResult> results = new ArrayList<>();
        for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));

        assertEquals(1, results.stream().filter(r -> r == InboxProcessingResult.PROCESSED).count(), results.toString());
        assertEquals(threads - 1, results.stream().filter(r -> r == InboxProcessingResult.DUPLICATE).count());
        assertCounts(1, 1, 1, 0);
    }

    // TC-04b: the second transaction waits on the unique index and sees the first one's result (commit or rollback).
    @Test
    void tc04SecondTransactionWaitsForTheFirstAndSeesItsOutcome() throws Exception {
        for (boolean firstCommits : new boolean[] {true, false}) {
            clean();
            var f = fresh();
            var event = validator.validate(f.json(), null);
            var firstInserted = new CountDownLatch(1);
            var release = new CountDownLatch(1);

            Future<InboxProcessingResult> first = pool.submit(() -> tx.execute(status -> {
                var r = inbox.process(event, metadata(f.json(), 0));
                firstInserted.countDown();
                await(release);
                if (!firstCommits) status.setRollbackOnly();
                return r;
            }));
            assertTrue(firstInserted.await(10, TimeUnit.SECONDS));
            Future<InboxProcessingResult> second = pool.submit(() -> inbox.process(event, metadata(f.json(), 1)));

            assertThrows(TimeoutException.class, () -> second.get(500, TimeUnit.MILLISECONDS),
                "the second transaction is blocked by the uncommitted row");
            release.countDown();
            assertEquals(InboxProcessingResult.PROCESSED, first.get(10, TimeUnit.SECONDS));
            assertEquals(firstCommits ? InboxProcessingResult.DUPLICATE : InboxProcessingResult.PROCESSED,
                second.get(10, TimeUnit.SECONDS), "firstCommits=" + firstCommits);
            assertCounts(1, 1, 1, 0);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // TC-05
    @Test
    void tc05FailureWritingNotificationRollsBackInboxThenRetrySucceeds() {
        var f = fresh();
        doThrow(new QueryTimeoutException("timeout simulado")).when(notifications).saveAndFlush(any());

        assertThrows(QueryTimeoutException.class, () -> deliver(f.json()));
        assertCounts(0, 0, 0, 0);

        reset(notifications); // the database responds again
        assertEquals(InboxProcessingResult.PROCESSED, deliver(f.json()), "the redelivery is processed normally");
        assertCounts(1, 1, 1, 0);
    }

    // TC-06
    @Test
    void tc06FailureWritingPayloadRollsBackEverything() {
        var f = fresh();
        // The transaction's last write fails, when Inbox and Notification have already been inserted.
        doThrow(new IllegalStateException("failure after writing")).when(payloads).saveAndFlush(any());
        var event = validator.validate(f.json(), null);
        assertThrows(IllegalStateException.class, () -> inbox.process(event, metadata(f.json(), 0)));
        assertCounts(0, 0, 0, 0);
        assertTrue(inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).isEmpty(),
            "without Inbox there is no false deduplication: the event can still be processed");
        reset(payloads);
        assertEquals(InboxProcessingResult.PROCESSED, inbox.process(event, metadata(f.json(), 0)));
    }

    // TC-07
    @Test
    void tc07SameEventIdWithDifferentContentIsConflictAndOriginalIsUntouched() {
        var f = fresh();
        deliver(f.json());
        String altered = InvitationEventFixtures.mutate(f.json(),
            r -> InvitationEventFixtures.data(r).put("companyName", "Otra Empresa"));

        assertEquals(InboxProcessingResult.CONFLICT, deliver(altered, 5));
        assertCounts(1, 1, 1, 1);
        var conflict = rejected.findByEventIdOrderByRejectedAtAsc(f.eventId(), PageRequest.of(0, 10)).getFirst();
        assertEquals(InboxErrors.EVENT_ID_CONFLICT, conflict.getErrorCode());
        assertEquals(5, conflict.getPartitionNumber());
        assertEquals(EventFingerprint.sha256Hex(altered), conflict.getRawPayloadSha256());
        var original = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();
        assertEquals(InboxStatus.PROCESSED, original.getStatus());
        assertNotEquals(conflict.getPayloadFingerprint(), original.getPayloadFingerprint());
        assertEquals("Comercial del Caribe", JSON.readTree(payloads.findAll().getFirst().getTemplateData())
            .get("companyName").asString());

        // Redelivery of the same conflicting message (same offset): it does not duplicate the quarantine.
        var m = new KafkaRecordMetadata(conflict.getConsumerName(), TOPIC, 5, conflict.getKafkaOffset(), now(), now(),
            EventFingerprint.sha256Hex(altered), altered.length());
        assertEquals(InboxProcessingResult.CONFLICT, inbox.process(validator.validate(altered, null), m));
        assertCounts(1, 1, 1, 1);
    }

    // TC-08
    @Test
    void tc08ExpiredEventIsRecordedAsExpiredWithoutProtectedMaterial() {
        var f = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com",
            now().minus(Duration.ofDays(3)), Duration.ofHours(48));
        assertEquals(InboxProcessingResult.PROCESSED, deliver(f.json()));
        assertCounts(1, 1, 0, 0);
        var n = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(f.eventId()).getFirst();
        assertEquals(NotificationStatus.EXPIRED, n.getStatus());
        assertFalse(n.isPending(), "it does not become available for sending");
        assertTrue(notifications.findByStatus(NotificationStatus.PENDING, PageRequest.of(0, 10)).isEmpty());
        assertTrue(payloads.findById(n.getId()).isEmpty(), "no encrypted material");
        assertEquals(InboxStatus.PROCESSED, inboxEvents
            .findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow().getStatus());
        assertEquals(f.event().data().expiresAt(), n.getExpiresAt());
        assertEquals(InboxProcessingResult.DUPLICATE, deliver(f.json()));
        assertCounts(1, 1, 0, 0);
    }

    // Identifiable rejection (OWNER role): Inbox REJECTED + quarantine, stable against redeliveries.
    @Test
    void identifiableInvalidEventIsRejectedOnceAndCreatesNoNotification() {
        var f = fresh();
        String owner = InvitationEventFixtures.mutate(f.json(), r -> InvitationEventFixtures.data(r).put("role", "OWNER"));
        var invalid = assertThrows(InvalidEventException.class, () -> validator.validate(owner, null));
        assertEquals("ROLE_NOT_INVITABLE", invalid.code());

        assertEquals(InboxProcessingResult.REJECTED, inbox.reject(invalid.identified(), invalid.code(), metadata(owner, 0)));
        assertEquals(InboxProcessingResult.REJECTED, inbox.reject(invalid.identified(), invalid.code(), metadata(owner, 1)));
        assertCounts(1, 0, 0, 1);
        var row = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();
        assertEquals(InboxStatus.REJECTED, row.getStatus());
        assertEquals("ROLE_NOT_INVITABLE", row.getLastErrorCode());
    }

    // TC-09
    @Test
    void tc09ConstraintsAndIndexesExistAndAreEnforced() {
        for (String index : List.of("uk_inbox_events_consumer_event", "uk_rejected_kafka_messages_record",
                                    "idx_rejected_kafka_messages_event")) {
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname = ?", Integer.class, index), index);
        }
        assertEquals(1, jdbc.queryForObject("""
            SELECT count(*) FROM pg_constraint WHERE conname = 'fk_notification_payloads_notification' AND confdeltype = 'c'
            """, Integer.class), "FK with ON DELETE CASCADE");

        var f = fresh();
        deliver(f.json());
        var row = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();

        // Uniqueness (consumer_name, event_id) enforced by the database, not only by the code.
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
            INSERT INTO inbox_events (id, consumer_name, event_id, event_type, event_version, source_service,
              aggregate_type, aggregate_id, topic, partition_number, kafka_offset, payload_fingerprint, status,
              occurred_at, received_at, created_at, updated_at, version)
            SELECT gen_random_uuid(), consumer_name, event_id, event_type, event_version, source_service,
              aggregate_type, aggregate_id, topic, partition_number, kafka_offset + 1000, payload_fingerprint,
              'RECEIVED', occurred_at, received_at, created_at, updated_at, 0
            FROM inbox_events WHERE id = ?""", row.getId()));
        // The same eventId with another logical consumer is accepted.
        assertEquals(1, jdbc.update("""
            INSERT INTO inbox_events (id, consumer_name, event_id, event_type, event_version, source_service,
              aggregate_type, aggregate_id, topic, partition_number, kafka_offset, payload_fingerprint, status,
              occurred_at, received_at, created_at, updated_at, version)
            SELECT gen_random_uuid(), 'otro-consumidor', event_id, event_type, event_version, source_service,
              aggregate_type, aggregate_id, topic, partition_number, kafka_offset, payload_fingerprint,
              'RECEIVED', occurred_at, received_at, created_at, updated_at, 0
            FROM inbox_events WHERE id = ?""", row.getId()));

        // Consistent statuses: PROCESSED requires processed_at; REJECTED requires a code; 64-character hexadecimal fingerprint.
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE inbox_events SET processed_at = NULL WHERE id = ?", row.getId()));
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE inbox_events SET status = 'REJECTED' WHERE id = ?", row.getId()));
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE inbox_events SET payload_fingerprint = 'xyz' WHERE id = ?", row.getId()));

        // Payload without a notification and payload that is not a JSON object.
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
            INSERT INTO notification_payloads (notification_id, payload_version, template_data, created_at, updated_at, version)
            VALUES (gen_random_uuid(), 1, '{}'::jsonb, now(), now(), 0)"""));
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE notification_payloads SET template_data = '[]'::jsonb"));

        // Quarantine: one record per Kafka coordinate and without a column for the original payload.
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
            INSERT INTO rejected_kafka_messages (id, consumer_name, topic, partition_number, kafka_offset, error_code,
              payload_bytes, record_timestamp, received_at, rejected_at)
            VALUES (gen_random_uuid(), 'c', 't', 0, -1, 'X', 0, now(), now(), now())"""), "negative offset");
        jdbc.update("""
            INSERT INTO rejected_kafka_messages (id, consumer_name, topic, partition_number, kafka_offset, error_code,
              payload_bytes, record_timestamp, received_at, rejected_at)
            VALUES (gen_random_uuid(), 'c', 't', 0, 1, 'X', 0, now(), now(), now())""");
        var duplicate = assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
            INSERT INTO rejected_kafka_messages (id, consumer_name, topic, partition_number, kafka_offset, error_code,
              payload_bytes, record_timestamp, received_at, rejected_at)
            VALUES (gen_random_uuid(), 'c', 't', 0, 1, 'Y', 0, now(), now(), now())"""));
        // logServerErrorDetail=false: the message (which Hibernate/Spring may log) does not include the values.
        assertFalse(duplicate.getMessage().contains("Key ("), "no server Detail in the exception");
        List<String> columns = jdbc.queryForList("""
            SELECT column_name FROM information_schema.columns WHERE table_name = 'rejected_kafka_messages'""", String.class);
        assertFalse(columns.stream().anyMatch(c -> c.equals("payload") || c.contains("raw_payload") && !c.endsWith("sha256")),
            columns.toString());
        // Deleting the notification deletes its payload (without orphans holding encrypted material).
        jdbc.update("DELETE FROM notifications");
        assertEquals(0, count("notification_payloads"));
    }
}
