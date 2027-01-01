package com.sanigest.company.messaging.consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.dtos.query.AuditLogQuery;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.AuditLogEntry;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.exceptions.CompanyAuthorizationErrors;
import com.sanigest.company.repository.AuditLogRepository;
import com.sanigest.company.service.AuditLogService;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

/** Kafka records (without a broker) stored in a real PostgreSQL and read back as the audit log. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(AuditLogRepository.class)
@DirtiesContext
class DocumentAuditConsumerIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicLong OFFSETS = new AtomicLong();
    private static final AtomicLong COMPANIES = new AtomicLong(1000);
    /** Already January 2 in UTC, still January 1 in Santo Domingo. */
    private static final Instant NOW = Instant.parse("2027-01-02T02:00:00Z");
    private static final UUID ACTOR = UUID.randomUUID();

    @Autowired private AuditLogRepository repository;
    @Autowired private JdbcTemplate jdbc;

    private final CompanyAuthorizationService authorization = mock(CompanyAuthorizationService.class);
    private AuditLogService service;
    private DocumentAuditConsumer consumer;
    private long company;

    @BeforeEach
    void setUp() {
        // The table cannot be emptied: each test has its own company.
        company = COMPANIES.incrementAndGet();
        service = new AuditLogService(repository, authorization, Clock.fixed(NOW, ZoneOffset.UTC));
        consumer = new DocumentAuditConsumer(mock(MessagingService.class), service, DocumentAuditedEvent.DEFAULT_TOPIC,
            ConsumerOptions.defaults());
    }

    @Test
    void aChangeTellsWhoWhenBeforeAndAfterAndARedeliveryIsIgnored() {
        var edit = event(NOW, Action.UPDATED, "invoice-1", new Change("total", "50000.00", "45000.00"),
            new Change("email", null, null));
        consumer.onRecord(record(edit));
        consumer.onRecord(record(edit));

        var page = service.list(company, ACTOR, query(null, null, null, null, null));
        assertEquals(1, page.totalElements());
        assertEquals(new AuditLogEntry(edit.eventId(), edit.occurredAt(), ACTOR, null, "UPDATED", "SALES_INVOICE", "invoice-1",
            "FAC-1", null, null, "Precio acordado", List.of(new AuditLogEntry.Change("total", "50000.00", "45000.00"),
                new AuditLogEntry.Change("email", null, null)), 0), page.items().getFirst());
    }

    @Test
    void readsTheActionsOnTheCompanyTogetherNewestFirstAndNothingOfAnotherCompany() {
        var first = event(NOW.minusSeconds(60), Action.CREATED, "invoice-1");
        var second = event(NOW, Action.UPDATED, "invoice-1");
        var sameInstant = event(NOW, Action.ISSUED, "invoice-1");
        for (var event : List.of(first, second, sameInstant)) consumer.onRecord(record(event));
        insertCompanyAction(company, "MEMBER_ROLE_CHANGED", NOW.minusSeconds(30), "fromRole=CASHIER,toRole=BILLER");
        insertCompanyAction(company + 5000, "MEMBER_SUSPENDED", NOW, "role=CASHIER");
        consumer.onRecord(record(DocumentAuditedEvent.of(NOW, new Data(company + 5000, ACTOR, Action.VOIDED,
            DocumentType.SALES_INVOICE, "invoice-1", null, null, List.of()))));

        var page = service.list(company, ACTOR, query(null, null, null, null, null));
        assertEquals(List.of("ISSUED", "UPDATED", "MEMBER_ROLE_CHANGED", "CREATED"), actions(page.items()));
        var role = page.items().get(2);
        assertEquals("MEMBERSHIP", role.documentType());
        assertEquals(List.of(new AuditLogEntry.Change("role", "CASHIER", "BILLER")), role.changes());
        assertNotNull(role.targetUserId());

        var lastPage = service.list(company, ACTOR,
            new AuditLogQuery(PageQuery.of(1, 3), null, null, null, null, null, null));
        assertEquals(List.of("CREATED"), actions(lastPage.items()));
        assertEquals(2, lastPage.totalPages());
    }

    @Test
    void filtersByDayPersonDocumentAndAction() {
        // 23:30 of December 31 and 00:30 of January 1 in Santo Domingo.
        consumer.onRecord(record(event(Instant.parse("2027-01-01T03:30:00Z"), Action.CREATED, "invoice-1")));
        consumer.onRecord(record(event(Instant.parse("2027-01-01T04:30:00Z"), Action.ISSUED, "invoice-1")));
        consumer.onRecord(record(event(Instant.parse("2025-06-01T12:00:00Z"), Action.CREATED, "invoice-2")));
        insertCompanyAction(company, "MONTH_CLOSED", NOW, "closedThrough=2026-11-30");
        var newYear = LocalDate.of(2027, 1, 1);

        assertEquals(List.of("MONTH_CLOSED", "ISSUED"), list(newYear, newYear, null, null, null));
        assertEquals(List.of("CREATED"), list(newYear.minusDays(1), newYear.minusDays(1), null, null, null));
        // Without days, the last year; of one document, everything.
        assertEquals(List.of("MONTH_CLOSED", "ISSUED", "CREATED"), list(null, null, null, null, null));
        assertEquals(List.of("CREATED"), list(null, null, "SALES_INVOICE", "invoice-2", null));
        assertEquals(List.of("ISSUED", "CREATED"), list(null, null, "SALES_INVOICE", null, null));
        assertEquals(List.of(), list(null, null, "QUOTE", "invoice-1", null));
        assertEquals(List.of("MONTH_CLOSED"), list(null, null, null, null, "MONTH_CLOSED"));
        assertEquals(0, service.list(company, ACTOR, new AuditLogQuery(PageQuery.of(0, 50), null, null, UUID.randomUUID(), null,
            null, null)).totalElements());
        assertThrows(ServiceException.class, () -> list(newYear.minusDays(366), newYear, null, null, null));
    }

    @Test
    void whoeverLacksThePermissionReadsNothing() {
        doThrow(CompanyAuthorizationErrors.denied()).when(authorization)
            .requirePermission(any(), any(), eq(CompanyPermission.AUDIT_READ));
        assertThrows(ServiceException.class, () -> list(null, null, null, null, null));
    }

    @Test
    void theHistoryCannotBeChangedOrDeleted() {
        consumer.onRecord(record(event(NOW, Action.UPDATED, "invoice-1")));
        for (String sql : List.of("UPDATE document_audit_events SET reason = 'x'", "DELETE FROM document_audit_events",
                "TRUNCATE document_audit_events")) {
            var error = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.execute(sql), sql);
            assertTrue(error.getMostSpecificCause().getMessage().contains("insert-only"), sql);
        }
        assertEquals(List.of("UPDATED"), list(null, null, null, null, null));
    }

    @Test
    void anInvalidMessageGoesToQuarantineAndDoesNotStopTheRest() {
        int before = count();
        var valid = event(NOW, Action.UPDATED, "invoice-1");
        String json = JSON.writeValueAsString(valid);
        consumer.onRecord(record(null, null));
        consumer.onRecord(record("{", null));
        consumer.onRecord(record(json.replace("\"UPDATED\"", "\"LOST\""), null));
        consumer.onRecord(record(json.replace("audit.document.recorded", "audit.other"), null));
        consumer.onRecord(record(json.replace("\"eventVersion\":1", "\"eventVersion\":2"), null));
        consumer.onRecord(record(json, UUID.randomUUID().toString()));
        // The database does not take this character.
        consumer.onRecord(record(json.replace("\"FAC-1\"", "\"FAC\\u0000\""), valid.id()));
        assertEquals(before + 7, count());
        // A field added later does not get in the way.
        consumer.onRecord(record(json.replaceFirst("\\{", "{\"added\":1,"), valid.id()));
        assertEquals(before + 7, count());
        assertEquals(List.of("UPDATED"), list(null, null, null, null, null));
    }

    private List<String> list(LocalDate from, LocalDate to, String type, String document, String action) {
        return actions(service.list(company, ACTOR, query(from, to, type, document, action)).items());
    }

    private static AuditLogQuery query(LocalDate from, LocalDate to, String type, String document, String action) {
        return new AuditLogQuery(PageQuery.of(0, AuditLogQuery.DEFAULT_SIZE), from, to, null, type, document, action);
    }

    private static List<String> actions(List<AuditLogEntry> entries) {
        return entries.stream().map(AuditLogEntry::action).toList();
    }

    private int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM rejected_audit_messages", Integer.class);
    }

    private void insertCompanyAction(long companyId, String action, Instant at, String details) {
        jdbc.update("INSERT INTO audit_events (id, action, actor_service, actor_user_id, company_id, details, occurred_at,"
                + " outcome, target_type, target_user_id) VALUES (?, ?, 'company-service', ?, ?, ?, ?, 'SUCCESS', 'MEMBERSHIP', ?)",
            UUID.randomUUID(), action, ACTOR, companyId, details, java.sql.Timestamp.from(at), UUID.randomUUID());
    }

    private DocumentAuditedEvent event(Instant at, Action action, String document, Change... changes) {
        return DocumentAuditedEvent.of(at, new Data(company, ACTOR, action, DocumentType.SALES_INVOICE, document, "FAC-1",
            "Precio acordado", List.of(changes)));
    }

    private static IncomingRecord record(DocumentAuditedEvent event) {
        return record(JSON.writeValueAsString(event), event.id());
    }

    private static IncomingRecord record(String value, String headerId) {
        return new IncomingRecord(DocumentAuditedEvent.DEFAULT_TOPIC, 0, OFFSETS.incrementAndGet(), "10", value, NOW,
            headerId == null ? Map.of() : Map.of(MessagingService.EVENT_ID_HEADER, headerId));
    }
}
