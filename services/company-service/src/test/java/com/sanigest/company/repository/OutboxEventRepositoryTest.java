package com.sanigest.company.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.ClockConfig;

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
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;
import com.sanigest.company.service.OutboxEventService;
import com.sanigest.company.mappers.OutboxPayloadSerializer;

/** outbox_events contra PostgreSQL real, con las restricciones de db/outbox-events.sql (TC-10). */
@Testcontainers
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({OutboxEventService.class, OutboxPayloadSerializer.class, ClockConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class OutboxEventRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired private OutboxEventRepository repository;
    @Autowired private OutboxEventService service;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void persistsPendingEventWithJsonbObjectPayload() {
        var id = UUID.randomUUID();
        repository.saveAndFlush(event(id, "COMPANY_INVITATION", UUID.randomUUID().toString(), "company.invitation.created", now));

        var stored = repository.findById(id).orElseThrow();
        assertEquals(OutboxStatus.PENDING, stored.getStatus());
        assertEquals(0, stored.getAttempts());
        assertEquals(now, stored.getNextAttemptAt());
        assertEquals(0L, stored.getVersion());
        assertEquals("object", jdbc.queryForObject("SELECT jsonb_typeof(payload) FROM outbox_events WHERE id = ?", String.class, id));
        assertEquals("data", jdbc.queryForObject("SELECT payload->>'kind' FROM outbox_events WHERE id = ?", String.class, id));
    }

    @Test
    void findsDueEventsInBoundedBatchesAndEventsByAggregate() {
        String aggregate = UUID.randomUUID().toString();
        var due = repository.saveAndFlush(event(UUID.randomUUID(), "TEST_AGGREGATE", aggregate, "test.first", now.minusSeconds(60)));
        var later = repository.saveAndFlush(event(UUID.randomUUID(), "TEST_AGGREGATE", aggregate, "test.second", now.plusSeconds(3600)));

        var dueIds = repository.findByStatusAndNextAttemptAtLessThanEqual(OutboxStatus.PENDING, now, PageRequest.of(0, 500))
            .stream().map(OutboxEvent::getId).toList();
        assertTrue(dueIds.contains(due.getId()));
        assertFalse(dueIds.contains(later.getId()));
        assertEquals(1, repository.findByStatusAndNextAttemptAtLessThanEqual(OutboxStatus.PENDING, now.plusSeconds(7200),
            PageRequest.of(0, 1)).size());

        assertEquals(List.of(due.getId(), later.getId()),
            repository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc("TEST_AGGREGATE", aggregate).stream()
                .map(OutboxEvent::getId).toList());
    }

    @Test
    void onlyOneDeliveryEventPerInvitationAndValidityWindowButOtherEventsAreAllowed() {
        String invitationId = UUID.randomUUID().toString();
        repository.saveAndFlush(event(UUID.randomUUID(), "COMPANY_INVITATION", invitationId, "company.invitation.created", now));

        // Un payload sin data.expiresAt no evade la restricción (NULLS NOT DISTINCT).
        var e = assertThrows(DataIntegrityViolationException.class, () -> repository.saveAndFlush(
            event(UUID.randomUUID(), "COMPANY_INVITATION", invitationId, "company.invitation.created", now)));
        assertViolates(e, "uk_outbox_invitation_delivery");

        // Reenvío: misma invitación, vigencia nueva ⇒ se permite; repetir esa misma vigencia no.
        String renewed = "{\"data\":{\"expiresAt\":\"2026-03-03T10:00:00Z\"}}";
        repository.saveAndFlush(new OutboxEvent(UUID.randomUUID(), "COMPANY_INVITATION", invitationId,
            "company.invitation.created", 1, "test.topic", invitationId, renewed, now));
        var again = assertThrows(DataIntegrityViolationException.class, () -> repository.saveAndFlush(
            new OutboxEvent(UUID.randomUUID(), "COMPANY_INVITATION", invitationId, "company.invitation.created", 1,
                "test.topic", invitationId, renewed, now)));
        assertViolates(again, "uk_outbox_invitation_delivery");

        // Otro tipo de evento del mismo agregado sí se permite.
        repository.saveAndFlush(event(UUID.randomUUID(), "COMPANY_INVITATION", invitationId, "company.invitation.revoked", now));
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
        Instant t = now;
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", -1, 1, "{}", null, null, null)), "ck_outbox_events_attempts");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 0, "{}", null, null, null)), "ck_outbox_events_event_version");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "\"{}\"", null, null, null)), "ck_outbox_events_payload_object");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PUBLISHED", 1, 1, "{}", null, null, null)), "ck_outbox_events_published");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "{}", t, null, null)), "ck_outbox_events_published");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PROCESSING", 1, 1, "{}", null, null, null)), "ck_outbox_events_lease");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PENDING", 0, 1, "{}", null, "publisher-1", t)), "ck_outbox_events_lease");

        var valid = UUID.randomUUID();
        insertRaw(valid, "PUBLISHED", 1, 1, "{}", t, null, null);
        insertRaw(UUID.randomUUID(), "PROCESSING", 1, 1, "{}", null, "publisher-1", t.plusSeconds(30));
        // claim_id solo existe mientras el evento está reclamado.
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE outbox_events SET claim_id = gen_random_uuid() WHERE id = ?", valid)), "ck_outbox_events_claim");
        // Un evento reclamado ha contado al menos un intento.
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(UUID.randomUUID(), "PROCESSING", 0, 1, "{}", null, "publisher-1", t.plusSeconds(30))),
            "ck_outbox_events_claimed_attempts");
        // last_error tiene longitud limitada.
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
        assertTrue(indexes.stream().noneMatch(i -> i.startsWith("uk_outbox_invitation_created ")),
            "El índice anterior (uno por invitación) se elimina: impedía el reenvío");
        assertEquals("jsonb", jdbc.queryForObject(
            "SELECT data_type FROM information_schema.columns WHERE table_name = 'outbox_events' AND column_name = 'payload'", String.class));
    }

    @Test
    void appendRequiresAnActiveTransaction() {
        var message = new OutboxMessage(UUID.randomUUID(), "test.event", 1, "TEST", "1", "topic", "1", () -> "irrelevante");
        assertThrows(IllegalTransactionStateException.class, () -> service.append(message));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'test.event'", Integer.class));
    }

    private static OutboxEvent event(UUID id, String aggregateType, String aggregateId, String eventType, Instant at) {
        return new OutboxEvent(id, aggregateType, aggregateId, eventType, 1, "test.topic", aggregateId, "{\"kind\":\"data\"}", at);
    }

    private void insertRaw(UUID id, String status, int attempts, int version, String payload, Instant publishedAt,
                           String lockedBy, Instant lockedUntil) {
        jdbc.update("""
            INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                payload, status, attempts, next_attempt_at, created_at, updated_at, published_at, locked_by, locked_until,
                claim_id, version)
            VALUES (?, 'TEST', ?, 'test.raw', ?, 'test.topic', ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""",
            id, id.toString(), version, id.toString(), payload, status, attempts, ts(now), ts(now), ts(now),
            publishedAt == null ? null : ts(publishedAt), lockedBy, lockedUntil == null ? null : ts(lockedUntil),
            // Toda reclamación PROCESSING lleva claim_id (ck_outbox_events_claim, db/outbox-publisher.sql).
            "PROCESSING".equals(status) ? UUID.randomUUID() : null);
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }

    private static void assertIndex(List<String> indexes, String name, String fragment) {
        assertTrue(indexes.stream().anyMatch(i -> i.startsWith(name + " ") && i.contains(fragment)),
            () -> name + " con " + fragment + " no encontrado en " + indexes);
    }

    private static void assertViolates(Throwable e, String constraint) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(constraint)) {
                return;
            }
        }
        fail("Se esperaba una violación de " + constraint + ": " + e);
    }
}
