package com.sanigest.notification.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.NotificationServiceApplication;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;

import jakarta.persistence.EntityManagerFactory;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * notifications against a real PostgreSQL 17, with the schema of the Flyway migrations.
 * Without a test transaction: each operation commits as in production.
 */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class NotificationRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17")
        .withDatabaseName("sanigest_notification")
        .withUsername("notification_service");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = NotificationServiceApplication.class)
    static class JpaTestConfiguration {}

    private final Instant now = Instant.parse("2026-01-10T10:00:00Z");

    @Autowired private NotificationRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notifications");
    }

    /** Without a migration that extends the rule, the rows of a new type would be rejected (PERSISTENCE_REJECTED). */
    @Test
    void theDatabaseAcceptsEveryNotificationType() {
        String rule = jdbc.queryForObject(
            "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'notifications_type_check'", String.class);
        for (NotificationType type : NotificationType.values()) {
            assertTrue(rule.contains("'" + type.name() + "'"), "missing " + type + " in notifications_type_check");
        }
    }

    private static Notification.Draft draft(UUID eventId, String recipient) {
        return new Notification.Draft(eventId, "company-service", "corr-1", 7L, UUID.randomUUID().toString(),
            NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, recipient, "company-invitation", 1,
            Instant.parse("2026-01-12T10:00:00Z"));
    }

    private Notification save(UUID eventId, String recipient, Instant at) {
        return repository.saveAndFlush(Notification.create(draft(eventId, recipient), at));
    }

    @Test
    void tc01_persistsValidNotification() {
        var eventId = UUID.randomUUID();
        var saved = save(eventId, "Ana@Example.com", now);

        var stored = repository.findById(saved.getId()).orElseThrow();
        assertEquals(saved.getId(), stored.getId());
        assertEquals(eventId, stored.getSourceEventId());
        assertEquals("company-service", stored.getSourceService());
        assertEquals(NotificationChannel.EMAIL, stored.getChannel());
        assertEquals(NotificationType.COMPANY_INVITATION, stored.getType());
        assertEquals("ana@example.com", stored.getRecipient());
        assertEquals(NotificationStatus.PENDING, stored.getStatus());
        assertEquals(0, stored.getAttempts());
        assertEquals(now, stored.getCreatedAt());
        assertEquals(now, stored.getUpdatedAt());
        assertEquals(now, stored.getNextAttemptAt());
        assertEquals(0L, stored.getVersion());
        assertNull(stored.getSentAt());
        assertNull(stored.getClaimId());
        // Enums as text.
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM notifications WHERE id = ?", String.class, saved.getId()));
        assertEquals("EMAIL", jdbc.queryForObject("SELECT channel FROM notifications WHERE id = ?", String.class, saved.getId()));
    }

    @Test
    void tc02_rejectsEquivalentDeliveryForTheSameEvent() {
        var eventId = UUID.randomUUID();
        save(eventId, "ana@example.com", now);

        // Same address with other capitalization: after normalizing it is the same delivery.
        var exception = assertThrows(DataIntegrityViolationException.class,
            () -> save(eventId, "ANA@example.com ", now));
        assertTrue(exception.getMostSpecificCause().getMessage().contains("uk_notifications_source_delivery"));
        assertEquals(1, repository.findBySourceEventIdOrderByCreatedAtAscIdAsc(eventId).size());
    }

    @Test
    void tc03_allowsIndependentDeliveries() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        save(first, "ana@example.com", now);
        save(second, "ana@example.com", now);
        // Same event, another recipient: a different, legitimate delivery.
        save(first, "luis@example.com", now);

        assertEquals(3, repository.count());
        assertEquals(2, repository.findBySourceEventIdOrderByCreatedAtAscIdAsc(first).size());
    }

    @Test
    void tc04_repositoryQueries() {
        var eventId = UUID.randomUUID();
        var due = save(eventId, "ana@example.com", now.minusSeconds(60));
        var later = save(UUID.randomUUID(), "luis@example.com", now.plusSeconds(3600));
        var cancelled = save(UUID.randomUUID(), "eva@example.com", now.minusSeconds(120));
        cancelled.cancel(now);
        repository.saveAndFlush(cancelled);

        assertEquals(List.of(due.getId()), repository.findBySourceEventIdOrderByCreatedAtAscIdAsc(eventId).stream()
            .map(Notification::getId).toList());
        assertEquals(due.getId(), repository.findBySourceEventIdAndTypeAndChannelAndRecipient(eventId,
            NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, "ana@example.com").orElseThrow().getId());
        assertTrue(repository.findBySourceEventIdAndTypeAndChannelAndRecipient(eventId,
            NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, "otro@example.com").isEmpty());

        var page = repository.findByStatus(NotificationStatus.PENDING, PageRequest.of(0, 1, Sort.by("createdAt")));
        assertEquals(2, page.getTotalElements());
        assertEquals(1, page.getContent().size());
        assertEquals(due.getId(), page.getContent().getFirst().getId());
        assertEquals(1, repository.findByStatus(NotificationStatus.CANCELLED, PageRequest.of(0, 10)).getTotalElements());

        var eligible = repository.findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
            NotificationStatus.PENDING, now, PageRequest.of(0, 50));
        assertEquals(List.of(due.getId()), eligible.stream().map(Notification::getId).toList(),
            "neither future nor cancelled ones are eligible");
        var all = repository.findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
            NotificationStatus.PENDING, now.plusSeconds(7200), PageRequest.of(0, 50));
        assertEquals(List.of(due.getId(), later.getId()), all.stream().map(Notification::getId).toList());
        assertEquals(1, repository.findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
            NotificationStatus.PENDING, now.plusSeconds(7200), PageRequest.of(0, 1)).size(), "bounded query");
    }

    @Test
    void tc05_schemaConstraintsAndIndexes() {
        var columns = jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'notifications' AND is_nullable = 'NO'",
            String.class);
        assertTrue(columns.containsAll(List.of("id", "source_event_id", "source_service", "type", "channel", "recipient",
            "template_key", "template_version", "status", "attempts", "next_attempt_at", "created_at", "updated_at",
            "version")), columns::toString);

        var constraints = Set.copyOf(jdbc.queryForList(
            "SELECT conname FROM pg_constraint WHERE conrelid = 'notifications'::regclass", String.class));
        assertTrue(constraints.containsAll(Set.of("ck_notifications_attempts", "ck_notifications_template_version",
            "ck_notifications_text_fields", "ck_notifications_company_id", "ck_notifications_dates",
            "ck_notifications_sent", "ck_notifications_claim", "ck_notifications_claimed_attempts")), constraints::toString);
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM pg_constraint WHERE conrelid = 'notifications'::regclass AND contype = 'f'", Integer.class),
            "no foreign keys");

        var indexes = jdbc.queryForList("SELECT indexname || ' ' || indexdef FROM pg_indexes WHERE tablename = 'notifications'",
            String.class);
        assertTrue(indexes.stream().anyMatch(index ->
            index.startsWith("uk_notifications_source_delivery CREATE UNIQUE INDEX")
            && index.contains("(source_event_id, type, channel, recipient)")), indexes::toString);
        assertTrue(indexes.stream().anyMatch(index -> index.startsWith("idx_notifications_pending ")
            && index.contains("(next_attempt_at, created_at, id)")
            && index.contains("WHERE ((status)::text = 'PENDING'::text)")));
        assertTrue(indexes.stream().anyMatch(index -> index.startsWith("idx_notifications_processing_lease ")
            && index.contains("(locked_until)") && index.contains("'PROCESSING'")));
        assertEquals(1, indexes.stream().filter(index -> index.contains("(source_event_id")).count(),
            "no duplicate index");

        var expiresAt = Timestamp.from(now);
        var later = Timestamp.from(now.plusSeconds(60));
        var earlier = Timestamp.from(now.minusSeconds(60));
        // Valid insertion through SQL: the reference for the invalid cases.
        assertDoesNotThrow(() -> insert("PENDING", 0, 1, expiresAt, expiresAt, null, null, null, null, later));

        assertViolation("ck_notifications_attempts",
            () -> insert("PENDING", -1, 1, expiresAt, expiresAt, null, null, null, null, later));
        assertViolation("ck_notifications_template_version",
            () -> insert("PENDING", 0, 0, expiresAt, expiresAt, null, null, null, null, later));
        assertViolation("ck_notifications_dates",
            () -> insert("PENDING", 0, 1, expiresAt, earlier, null, null, null, null, later));
        assertViolation("ck_notifications_dates",
            () -> insert("PENDING", 0, 1, expiresAt, expiresAt, null, null, null, null, earlier));
        assertViolation("ck_notifications_sent",
            () -> insert("SENT", 1, 1, expiresAt, expiresAt, null, null, null, null, later));
        assertViolation("ck_notifications_sent",
            () -> insert("PENDING", 0, 1, expiresAt, expiresAt, later, null, null, null, later));
        assertViolation("ck_notifications_claim",
            () -> insert("PROCESSING", 1, 1, expiresAt, expiresAt, null, "worker", later, null, later));
        assertViolation("ck_notifications_claim",
            () -> insert("PENDING", 0, 1, expiresAt, expiresAt, null, null, null, UUID.randomUUID(), later));
        assertViolation("ck_notifications_claimed_attempts",
            () -> insert("PROCESSING", 0, 1, expiresAt, expiresAt, null, "worker", later, UUID.randomUUID(), later));
        assertDoesNotThrow(() -> insert("PROCESSING", 1, 1, expiresAt, expiresAt, null, "worker", later,
            UUID.randomUUID(), later));
        assertDoesNotThrow(() -> insert("SENT", 1, 1, expiresAt, expiresAt, later, null, null, null, later));

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "INSERT INTO notifications (id, source_event_id, source_service, type, channel, recipient, template_key, "
                + "template_version, status, attempts, next_attempt_at, created_at, updated_at, version) "
                + "VALUES (?, NULL, 'company-service', 'COMPANY_INVITATION', 'EMAIL', 'x@example.com', 'k', 1, 'PENDING', 0, ?, ?, ?, 0)",
            UUID.randomUUID(), expiresAt, expiresAt, expiresAt), "source_event_id is NOT NULL");
    }

    private void insert(String status, int attempts, int templateVersion, Timestamp created, Timestamp updated,
                        Timestamp sentAt, String lockedBy, Timestamp lockedUntil, UUID claimId, Timestamp expiresAt) {
        jdbc.update("INSERT INTO notifications (id, source_event_id, source_service, company_id, reference_id, type, "
                + "channel, recipient, template_key, template_version, status, attempts, next_attempt_at, expires_at, "
                + "created_at, updated_at, sent_at, locked_by, locked_until, claim_id, version) "
                + "VALUES (?, ?, 'company-service', 7, 'ref', 'COMPANY_INVITATION', 'EMAIL', 'x@example.com', "
                + "'company-invitation', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
            UUID.randomUUID(), UUID.randomUUID(), templateVersion, status, attempts, created, expiresAt, created,
            updated, sentAt, lockedBy, lockedUntil, claimId);
    }

    private static void assertViolation(String constraint, Runnable action) {
        var exception = assertThrows(DataIntegrityViolationException.class, action::run);
        assertTrue(exception.getMostSpecificCause().getMessage().contains(constraint),
            () -> "expected " + constraint + ": " + exception.getMostSpecificCause().getMessage());
    }

    @Test
    void tc06_optimisticLockingDetectsConcurrentModification() {
        var id = save(UUID.randomUUID(), "ana@example.com", now).getId();

        try (var first = entityManagerFactory.createEntityManager(); var second = entityManagerFactory.createEntityManager()) {
            var firstNotification = first.find(Notification.class, id);
            var secondNotification = second.find(Notification.class, id);
            assertEquals(0L, firstNotification.getVersion());
            assertEquals(0L, secondNotification.getVersion());

            first.getTransaction().begin();
            firstNotification.cancel(now.plusSeconds(1));
            first.getTransaction().commit();

            second.getTransaction().begin();
            secondNotification.cancel(now.plusSeconds(2));
            var exception = assertThrows(jakarta.persistence.RollbackException.class,
                () -> second.getTransaction().commit());
            assertInstanceOf(jakarta.persistence.OptimisticLockException.class, exception.getCause());
        }

        var stored = repository.findById(id).orElseThrow();
        assertEquals(NotificationStatus.CANCELLED, stored.getStatus());
        assertEquals(1L, stored.getVersion());
        assertEquals(now.plusSeconds(1), stored.getUpdatedAt(), "the first modification prevails");
    }

    @Test
    void tc06_repositorySaveWithStaleVersionFails() {
        var stale = save(UUID.randomUUID(), "ana@example.com", now);
        var fresh = repository.findById(stale.getId()).orElseThrow();
        fresh.cancel(now.plusSeconds(1));
        repository.saveAndFlush(fresh);

        stale.cancel(now.plusSeconds(2));
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> repository.saveAndFlush(stale));
    }

    @Test
    void tc07_usesOnlyTheNotificationDatabase() {
        assertEquals("sanigest_notification", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals("notification_service", jdbc.queryForObject("SELECT current_user", String.class));
        var tables = jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name", String.class);
        assertEquals(List.of("flyway_schema_history", "inbox_events", "invitation_closures", "notification_payloads",
                "notifications",
                "rejected_kafka_messages"), tables,
            "only the service's own tables exist (no Company Service tables)");
        var mapped = entityManagerFactory.getMetamodel().getEntities().stream()
            .map(entityType -> entityType.getJavaType().getName()).sorted().toList();
        assertTrue(mapped.stream().allMatch(className -> className.startsWith("com.sanigest.notification.")),
            "no entities from other services");
        assertEquals(4, mapped.size(), mapped.toString());
    }

    @Test
    void timestampsKeepMicrosecondPrecision() {
        var at = Instant.parse("2026-01-10T10:00:00.123456Z");
        var saved = save(UUID.randomUUID(), "ana@example.com", at.plus(Duration.ofNanos(789)));
        assertEquals(at, repository.findById(saved.getId()).orElseThrow().getCreatedAt().truncatedTo(ChronoUnit.MICROS));
        assertEquals(at, repository.findById(saved.getId()).orElseThrow().getCreatedAt());
    }
}
