package com.sanigest.company.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** This service's outbox_events, as its migrations leave it: what libraries/outbox needs plus its own constraints. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import(ClockConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class OutboxTableTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired private OutboxWriter writer;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void theLibraryRecordsAPendingEvent() {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> writer.append(message(id)));

        var stored = jdbc.queryForMap("SELECT status, attempts, payload->>'id' AS id FROM outbox_events WHERE id = ?", id);
        assertEquals("PENDING", stored.get("status"));
        assertEquals(0, stored.get("attempts"));
        assertEquals(id.toString(), stored.get("id"));
    }

    @Test
    void onlyOneDeliveryEventPerInvitationAndValidityWindowButOtherEventsAreAllowed() {
        String invitationId = UUID.randomUUID().toString();
        insertInvitationEvent(invitationId, "company.invitation.created", "{}");

        // A payload without data.expiresAt does not bypass the constraint (NULLS NOT DISTINCT).
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertInvitationEvent(invitationId, "company.invitation.created", "{}")), "uk_outbox_invitation_delivery");

        // Resend: same invitation, new validity ⇒ allowed; repeating that same validity is not.
        String renewed = "{\"data\":{\"expiresAt\":\"2026-03-03T10:00:00Z\"}}";
        insertInvitationEvent(invitationId, "company.invitation.created", renewed);
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertInvitationEvent(invitationId, "company.invitation.created", renewed)), "uk_outbox_invitation_delivery");

        // Another event type of the same aggregate is allowed.
        insertInvitationEvent(invitationId, "company.invitation.revoked", "{}");
    }

    @Test
    void duplicateEventIdIsRejectedByThePrimaryKey() {
        var id = UUID.randomUUID();
        insertRaw(id, "PENDING", 0, 1, "{}", null, null, null);
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(id, "PENDING", 0, 1, "{}", null, null, null)), "outbox_events_pkey");
    }

    @Test
    void checkConstraintsRejectInconsistentRows() {
        Instant createdAt = now;
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", -1, 1, "{}", null, null, null)), "ck_outbox_events_attempts");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 0, "{}", null, null, null)), "ck_outbox_events_event_version");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "\"{}\"", null, null, null)), "ck_outbox_events_payload_object");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PUBLISHED", 1, 1, "{}", null, null, null)), "ck_outbox_events_published");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "{}", createdAt, null, null)),
            "ck_outbox_events_published");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PROCESSING", 1, 1, "{}", null, null, null)), "ck_outbox_events_lease");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "{}", null, "publisher-1", createdAt)),
            "ck_outbox_events_lease");

        var valid = UUID.randomUUID();
        insertRaw(valid, "PUBLISHED", 1, 1, "{}", createdAt, null, null);
        insertRaw(UUID.randomUUID(), "PROCESSING", 1, 1, "{}", null, "publisher-1", createdAt.plusSeconds(30));
        // claim_id only exists while the event is claimed.
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE outbox_events SET claim_id = gen_random_uuid() WHERE id = ?", valid)), "ck_outbox_events_claim");
        // A claimed event has counted at least one attempt.
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PROCESSING", 0, 1, "{}", null, "publisher-1",
                createdAt.plusSeconds(30))),
            "ck_outbox_events_claimed_attempts");
        // last_error has a limited length.
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE outbox_events SET last_error = ? WHERE id = ?", "x".repeat(1001), valid));
    }

    @Test
    void tc10_constraintsAndIndexesExistInPostgres() {
        var constraints = Set.copyOf(jdbc.queryForList(
            "SELECT conname FROM pg_constraint WHERE conrelid = 'outbox_events'::regclass", String.class));
        assertTrue(constraints.containsAll(Set.of("outbox_events_pkey", "ck_outbox_events_attempts",
            "ck_outbox_events_event_version", "ck_outbox_events_payload_object", "ck_outbox_events_published",
            "ck_outbox_events_lease", "ck_outbox_events_claim", "ck_outbox_events_claimed_attempts")), constraints::toString);

        var indexes = jdbc.queryForList("SELECT indexname || ' ' || indexdef FROM pg_indexes WHERE tablename = 'outbox_events'", String.class);
        assertIndex(indexes, "idx_outbox_pending_events", "(next_attempt_at, created_at, id) WHERE ((status)::text = 'PENDING'::text)");
        assertIndex(indexes, "idx_outbox_processing_lease", "(locked_until) WHERE ((status)::text = 'PROCESSING'::text)");
        assertIndex(indexes, "idx_outbox_aggregate", "(aggregate_type, aggregate_id)");
        assertIndex(indexes, "uk_outbox_invitation_delivery", "UNIQUE INDEX");
        assertTrue(indexes.stream().noneMatch(index -> index.startsWith("uk_outbox_invitation_created ")),
            "The previous index (one per invitation) is dropped: it prevented resending");
        assertEquals("jsonb", jdbc.queryForObject(
            "SELECT data_type FROM information_schema.columns WHERE table_name = 'outbox_events' AND column_name = 'payload'", String.class));
    }

    @Test
    void appendRequiresAnActiveTransaction() {
        int before = count();
        assertThrows(IllegalStateException.class, () -> writer.append(message(UUID.randomUUID())));
        assertEquals(before, count());
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
    }

    private record SampleEvent(String id) implements DomainEvent {}

    private static OutboxMessage message(UUID id) {
        return new OutboxMessage(id, "test.event", 1, "TEST", "1", "test.topic", "1", new SampleEvent(id.toString()));
    }

    private void insertInvitationEvent(String invitationId, String eventType, String payload) {
        jdbc.update("""
            INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                payload, status, attempts, next_attempt_at, created_at, updated_at)
            VALUES (?, 'COMPANY_INVITATION', ?, ?, 1, 'test.topic', ?, ?::jsonb, 'PENDING', 0, ?, ?, ?)""",
            UUID.randomUUID(), invitationId, eventType, invitationId, payload, ts(now), ts(now), ts(now));
    }

    private void insertRaw(UUID id, String status, int attempts, int version, String payload, Instant publishedAt,
                           String lockedBy, Instant lockedUntil) {
        jdbc.update("""
            INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                payload, status, attempts, next_attempt_at, created_at, updated_at, published_at, locked_by, locked_until,
                claim_id)
            VALUES (?, 'TEST', ?, 'test.raw', ?, 'test.topic', ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            id, id.toString(), version, id.toString(), payload, status, attempts, ts(now), ts(now), ts(now),
            publishedAt == null ? null : ts(publishedAt), lockedBy, lockedUntil == null ? null : ts(lockedUntil),
            // Every PROCESSING claim carries a claim_id (ck_outbox_events_claim).
            "PROCESSING".equals(status) ? UUID.randomUUID() : null);
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }

    private static void assertIndex(List<String> indexes, String name, String fragment) {
        assertTrue(indexes.stream().anyMatch(index -> index.startsWith(name + " ") && index.contains(fragment)),
            () -> name + " with " + fragment + " not found in " + indexes);
    }

    private static void assertViolates(Throwable throwable, String constraint) {
        for (Throwable createdAt = throwable; createdAt != null; createdAt = createdAt.getCause()) {
            if (createdAt.getMessage() != null && createdAt.getMessage().contains(constraint)) {
                return;
            }
        }
        fail("Expected a violation of " + constraint + ": " + throwable);
    }
}
