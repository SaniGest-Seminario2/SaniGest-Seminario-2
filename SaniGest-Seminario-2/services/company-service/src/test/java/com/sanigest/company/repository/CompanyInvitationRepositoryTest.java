package com.sanigest.company.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.security.InvitationTokenGenerator;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Invitaciones contra PostgreSQL real: el índice único parcial y las restricciones CHECK son específicos de
 * PostgreSQL y los crea db/company-invitations.sql tras la DDL de Hibernate (igual que en producción).
 * Sin la transacción de prueba de @DataJpaTest: cada operación se confirma de verdad.
 */
@Testcontainers
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyInvitationRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final UUID INVITER = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final InvitationTokenGenerator tokens = new InvitationTokenGenerator();
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired private CompanyRepository companies;
    @Autowired private CompanyInvitationRepository invitations;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;

    // --- TC-01 ---

    @Test
    void tc01_persistsValidPendingInvitation() {
        var company = company("TC01");
        var token = tokens.generate();

        var saved = invitations.saveAndFlush(new CompanyInvitation(company, "  Persona@Example.COM ",
            CompanyRole.ACCOUNTANT, token.tokenHash(), INVITER, now, now.plus(Duration.ofHours(48))));
        var found = invitations.findById(saved.getId()).orElseThrow();

        assertNotNull(found.getId());
        assertEquals(company.getId(), found.getCompany().getId());
        assertEquals("persona@example.com", found.getEmail());
        assertEquals(CompanyRole.ACCOUNTANT, found.getRole());
        assertEquals(InvitationStatus.PENDING, found.getStatus());
        assertEquals(token.tokenHash(), found.getTokenHash());
        assertEquals(INVITER, found.getInvitedBy());
        assertEquals(now, found.getCreatedAt());
        assertEquals(now, found.getUpdatedAt());
        assertEquals(now.plus(Duration.ofHours(48)), found.getExpiresAt());
        assertEquals(0L, found.getVersion());
        assertNull(found.getAcceptedBy());
        assertNull(found.getRevokedBy());
    }

    @Test
    void persistingInvitationCreatesNoMembership() {
        var company = company("SinMembresia");
        invitations.saveAndFlush(invitation(company, "nuevo@example.com"));

        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM company_memberships WHERE company_id = ?", Integer.class, company.getId()));
    }

    // --- TC-02 ---

    @Test
    void tc02_tableHasNoColumnForTheOriginalToken() {
        var columns = Set.copyOf(jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'company_invitations'",
            String.class));

        assertEquals(Set.of("id", "company_id", "email", "role", "token_hash", "status", "invited_by",
            "accepted_by", "revoked_by", "expires_at", "accepted_at", "revoked_at", "created_at", "updated_at",
            "version", "resend_count", "last_sent_at", "declined_by", "declined_at"), columns);
        // Reenvío y rechazo: contador, fechas y actor; nunca el token.
    }

    @Test
    void storesOnlyTheHashNeverTheRawToken() {
        var company = company("SoloHash");
        var token = tokens.generate();
        invitations.saveAndFlush(new CompanyInvitation(company, "hash@example.com", CompanyRole.VIEWER,
            token.tokenHash(), INVITER, now, now.plus(Duration.ofHours(48))));

        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM company_invitations i WHERE i::text LIKE ?", Integer.class,
            "%" + token.rawToken() + "%"));
    }

    // --- TC-03 ---

    @Test
    void tc03_rejectsDuplicatedTokenHash() {
        var hash = tokens.generate().tokenHash();
        invitations.saveAndFlush(new CompanyInvitation(company("TC03-A"), "a@example.com", CompanyRole.VIEWER,
            hash, INVITER, now, now.plus(Duration.ofHours(48))));

        var duplicated = new CompanyInvitation(company("TC03-B"), "b@example.com", CompanyRole.VIEWER,
            hash, INVITER, now, now.plus(Duration.ofHours(48)));
        var e = assertThrows(DataIntegrityViolationException.class, () -> invitations.saveAndFlush(duplicated));
        assertViolates(e, "uk_company_invitations_token_hash");
    }

    // --- TC-04 ---

    @Test
    void tc04_rejectsSecondPendingInvitationForSameCompanyAndNormalizedEmail() {
        var company = company("TC04");
        invitations.saveAndFlush(invitation(company, "duplicado@example.com"));

        var e = assertThrows(DataIntegrityViolationException.class,
            () -> invitations.saveAndFlush(invitation(company, " DUPLICADO@Example.com")));
        assertViolates(e, "uk_company_invitations_pending_email");
        assertEquals(1, countInvitations(company, "duplicado@example.com"));
    }

    // --- TC-05 ---

    @Test
    void tc05_sameEmailCanBeInvitedByDifferentCompanies() {
        var first = company("TC05-A");
        var second = company("TC05-B");

        invitations.saveAndFlush(invitation(first, "compartido@example.com"));
        invitations.saveAndFlush(invitation(second, "compartido@example.com"));

        assertTrue(invitations.existsByCompanyIdAndEmailAndStatus(first.getId(), "compartido@example.com", InvitationStatus.PENDING));
        assertTrue(invitations.existsByCompanyIdAndEmailAndStatus(second.getId(), "compartido@example.com", InvitationStatus.PENDING));
    }

    // --- TC-06 ---

    @Test
    void tc06_historyDoesNotBlockNewPendingInvitation() {
        var company = company("TC06");
        var email = "historial@example.com";

        var accepted = invitations.saveAndFlush(invitation(company, email));
        accepted.markAccepted(UUID.randomUUID(), now.plusSeconds(1));
        invitations.saveAndFlush(accepted);

        var revoked = invitations.saveAndFlush(invitation(company, email));
        revoked.markRevoked(INVITER, now.plusSeconds(2));
        invitations.saveAndFlush(revoked);

        var expired = invitations.saveAndFlush(invitation(company, email));
        expired.markExpired(expired.getExpiresAt());
        invitations.saveAndFlush(expired);

        invitations.saveAndFlush(invitation(company, email));

        assertEquals(4, countInvitations(company, email));
        assertEquals(1, invitations.findByCompanyIdAndStatus(company.getId(), InvitationStatus.PENDING,
            PageRequest.of(0, 10)).getTotalElements());
    }

    // --- TC-07 ---

    @Test
    void tc07_expiringOverduePendingInvitationAllowsNewOne() {
        var company = company("TC07");
        var email = "vencida@example.com";
        var overdue = invitations.saveAndFlush(new CompanyInvitation(company, email, CompanyRole.CASHIER,
            tokens.generate().tokenHash(), INVITER, now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1))));

        // Vencida pero todavía PENDING: el índice parcial depende del estado persistido.
        assertFalse(overdue.isAcceptable(now));
        assertThrows(DataIntegrityViolationException.class, () -> invitations.saveAndFlush(invitation(company, email)));

        overdue.markExpired(now);
        invitations.saveAndFlush(overdue);
        var renewed = invitations.saveAndFlush(invitation(company, email));

        assertEquals(InvitationStatus.EXPIRED, invitations.findById(overdue.getId()).orElseThrow().getStatus());
        assertEquals(InvitationStatus.PENDING, invitations.findById(renewed.getId()).orElseThrow().getStatus());
    }

    // --- TC-08 ---

    @Test
    void tc08_detectsConcurrentModificationWithOptimisticLocking() {
        var id = invitations.saveAndFlush(invitation(company("TC08"), "concurrente@example.com")).getId();

        // Dos contextos de persistencia independientes leen la misma versión.
        var first = invitations.findById(id).orElseThrow();
        var second = invitations.findById(id).orElseThrow();
        assertEquals(first.getVersion(), second.getVersion());

        second.markRevoked(INVITER, now.plusSeconds(1));
        invitations.saveAndFlush(second);

        first.markAccepted(UUID.randomUUID(), now.plusSeconds(2));
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> invitations.saveAndFlush(first));

        var stored = invitations.findById(id).orElseThrow();
        assertEquals(InvitationStatus.REVOKED, stored.getStatus());
        assertNull(stored.getAcceptedBy());
        assertEquals(1L, stored.getVersion());
    }

    // --- TC-09 ---

    @Test
    void tc09_foreignKeyRejectsUnknownCompany() {
        var e = assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(999_999L, "PENDING", "VIEWER", now.plus(Duration.ofHours(1)), null, null));
        assertViolates(e, "fk_company_invitations_company");
    }

    // --- TC-10 ---

    @Test
    void tc10_repositoryQueries() {
        var company = company("TC10");
        var other = company("TC10-otra");

        var first = invitations.saveAndFlush(new CompanyInvitation(company, "a@example.com", CompanyRole.VIEWER,
            tokens.generate().tokenHash(), INVITER, now, now.plus(Duration.ofHours(48))));
        invitations.saveAndFlush(new CompanyInvitation(company, "b@example.com", CompanyRole.BILLER,
            tokens.generate().tokenHash(), INVITER, now.plusSeconds(60), now.plus(Duration.ofHours(48))));
        var accepted = invitations.saveAndFlush(new CompanyInvitation(company, "c@example.com", CompanyRole.CASHIER,
            tokens.generate().tokenHash(), INVITER, now.plusSeconds(120), now.plus(Duration.ofHours(48))));
        accepted.markAccepted(UUID.randomUUID(), now.plusSeconds(180));
        invitations.saveAndFlush(accepted);
        var overdue = invitations.saveAndFlush(new CompanyInvitation(company, "d@example.com", CompanyRole.VIEWER,
            tokens.generate().tokenHash(), INVITER, now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1))));

        // Por hash del token.
        assertEquals(first.getId(), invitations.findByTokenHash(first.getTokenHash()).orElseThrow().getId());
        assertTrue(invitations.findByTokenHash(tokens.generate().tokenHash()).isEmpty());

        // Por empresa + id: no se alcanza la invitación desde otra empresa.
        assertTrue(invitations.findByCompanyIdAndId(company.getId(), first.getId()).isPresent());
        assertTrue(invitations.findByCompanyIdAndId(other.getId(), first.getId()).isEmpty());

        // Pendiente por correo.
        assertTrue(invitations.findByCompanyIdAndEmailAndStatus(company.getId(), "a@example.com", InvitationStatus.PENDING).isPresent());
        assertTrue(invitations.findByCompanyIdAndEmailAndStatus(company.getId(), "c@example.com", InvitationStatus.PENDING).isEmpty());
        assertTrue(invitations.existsByCompanyIdAndEmailAndStatus(company.getId(), "c@example.com", InvitationStatus.ACCEPTED));

        // Por estado.
        assertEquals(3, invitations.findByCompanyIdAndStatus(company.getId(), InvitationStatus.PENDING, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(1, invitations.findByCompanyIdAndStatus(company.getId(), InvitationStatus.ACCEPTED, PageRequest.of(0, 10)).getTotalElements());

        // Paginación ordenada.
        var page = invitations.findByCompanyId(company.getId(), PageRequest.of(0, 2, Sort.by(Sort.Direction.DESC, "createdAt")));
        assertEquals(4, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(List.of("c@example.com", "b@example.com"), page.map(CompanyInvitation::getEmail).getContent());
        assertTrue(invitations.findByCompanyId(other.getId(), PageRequest.of(0, 10)).isEmpty());

        // Vencidas pendientes, en lotes acotados.
        var overdueIds = invitations.findByStatusAndExpiresAtLessThanEqual(InvitationStatus.PENDING, now, PageRequest.of(0, 100))
            .stream().filter(i -> i.getCompany().getId().equals(company.getId())).map(CompanyInvitation::getId).toList();
        assertEquals(List.of(overdue.getId()), overdueIds);
        assertTrue(invitations.findByStatusAndExpiresAtLessThanEqual(InvitationStatus.PENDING, now, PageRequest.of(0, 1)).size() <= 1);
    }

    // --- TC-11 ---

    @Test
    void tc11_concurrentPendingInvitationsAllowAtMostOne() throws Exception {
        var company = company("TC11");
        var email = "carrera@example.com";
        var tx = new TransactionTemplate(transactionManager);
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> competitor = tx.execute(status -> {
                // Transacción 1: inserta y mantiene la transacción abierta.
                invitations.saveAndFlush(invitation(company, email));
                // Transacción 2, en otro hilo y otra conexión: queda bloqueada por el índice único.
                Future<?> future = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(s -> invitations.saveAndFlush(invitation(company, email))));
                awaitBlockedTransaction();
                return future;
            });

            // Al confirmarse la transacción 1, la 2 falla por la restricción.
            var e = assertThrows(ExecutionException.class, () -> competitor.get(30, TimeUnit.SECONDS));
            assertInstanceOf(DataIntegrityViolationException.class, e.getCause());
            assertViolates(e.getCause(), "uk_company_invitations_pending_email");
            assertEquals(1, countInvitations(company, email));
        } finally {
            executor.shutdownNow();
        }
    }

    // --- Restricciones presentes en PostgreSQL ---

    @Test
    void partialUniqueIndexAndChecksExistInPostgres() {
        var indexDefinition = jdbc.queryForObject(
            "SELECT indexdef FROM pg_indexes WHERE tablename = 'company_invitations' AND indexname = 'uk_company_invitations_pending_email'",
            String.class);
        assertTrue(indexDefinition.startsWith("CREATE UNIQUE INDEX"), indexDefinition);
        assertTrue(indexDefinition.contains("(company_id, email)"), indexDefinition);
        assertTrue(indexDefinition.contains("WHERE ((status)::text = 'PENDING'::text)"), indexDefinition);

        var constraints = Set.copyOf(jdbc.queryForList(
            "SELECT conname FROM pg_constraint WHERE conrelid = 'company_invitations'::regclass", String.class));
        assertTrue(constraints.containsAll(Set.of(
            "company_invitations_pkey",
            "fk_company_invitations_company",
            "uk_company_invitations_token_hash",
            "ck_company_invitations_role_not_owner",
            "ck_company_invitations_expiration",
            "ck_company_invitations_token_hash_format",
            "ck_company_invitations_accepted_fields",
            "ck_company_invitations_revoked_fields")), constraints::toString);

        var indexes = Set.copyOf(jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE tablename = 'company_invitations'", String.class));
        assertTrue(indexes.containsAll(Set.of(
            "idx_company_invitations_company_status_created", "idx_company_invitations_status_expires")), indexes::toString);
    }

    @Test
    void checkConstraintsRejectInconsistentRowsWrittenOutsideTheEntity() {
        long companyId = company("Checks").getId();
        Instant future = now.plus(Duration.ofHours(1));

        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "PENDING", "OWNER", future, null, null)), "ck_company_invitations_role_not_owner");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "PENDING", "VIEWER", now, null, null)), "ck_company_invitations_expiration");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "ACCEPTED", "VIEWER", future, null, null)), "ck_company_invitations_accepted_fields");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "PENDING", "VIEWER", future, UUID.randomUUID(), null)), "ck_company_invitations_accepted_fields");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "REVOKED", "VIEWER", future, null, null)), "ck_company_invitations_revoked_fields");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> insertRaw(companyId, "PENDING", "VIEWER", future, null, UUID.randomUUID())), "ck_company_invitations_revoked_fields");
        assertViolates(assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update(rawInsertSql(), companyId, "x@example.com", "VIEWER", "A".repeat(64), "PENDING",
                INVITER, null, null, ts(future), null, null, ts(now), ts(now))), "ck_company_invitations_token_hash_format");

        insertRaw(companyId, "PENDING", "VIEWER", future, null, null);
    }

    @Test
    void constraintsScriptIsIdempotent() throws Exception {
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/company-invitations.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/company-invitations.sql"));
        }
        // 5 originales + ck_company_invitations_resend + _declined_fields + _status y _role (reemplazan los CHECK de Hibernate).
        assertEquals(9, jdbc.queryForObject(
            "SELECT count(*) FROM pg_constraint WHERE conrelid = 'company_invitations'::regclass AND conname LIKE 'ck_company_invitations_%'",
            Integer.class));
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM pg_indexes WHERE indexname = 'uk_company_invitations_pending_email'", Integer.class));
    }

    // --- Utilidades ---

    private Company company(String name) {
        return companies.saveAndFlush(new Company(name, name + " SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1", UUID.randomUUID()));
    }

    private CompanyInvitation invitation(Company company, String email) {
        return new CompanyInvitation(company, email, CompanyRole.VIEWER, tokens.generate().tokenHash(), INVITER,
            now, now.plus(Duration.ofHours(48)));
    }

    private int countInvitations(Company company, String email) {
        return jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE company_id = ? AND email = ?",
            Integer.class, company.getId(), email);
    }

    /** Espera hasta que otra sesión quede esperando un bloqueo (la inserción concurrente). */
    private void awaitBlockedTransaction() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        fail("La transacción concurrente no llegó a bloquearse");
    }

    private void insertRaw(long companyId, String status, String role, Instant expiresAt, UUID acceptedBy, UUID revokedBy) {
        jdbc.update(rawInsertSql(), companyId, UUID.randomUUID() + "@example.com", role, tokens.generate().tokenHash(),
            status, INVITER, acceptedBy, revokedBy, ts(expiresAt), null, null, ts(now), ts(now));
    }

    private static String rawInsertSql() {
        return """
            INSERT INTO company_invitations (id, company_id, email, role, token_hash, status, invited_by, accepted_by,
                revoked_by, expires_at, accepted_at, revoked_at, created_at, updated_at, version)
            VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""";
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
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
