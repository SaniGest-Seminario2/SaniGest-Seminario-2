package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationEncryptionKey;
import com.sanigest.company.security.InvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.repository.OutboxRepository;
import com.sanigest.outbox.service.OutboxWriter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Transactional Outbox of invitations against a real PostgreSQL: the invitation and its event are committed
 * or rolled back together. The encryption and serialization failures are injected with switchable beans (not
 * mocks), so that the real transaction acts. There is no Kafka in the context.
 */
@Testcontainers
@DataJpaTest(properties = {
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({
    CompanyInvitationService.class, com.sanigest.company.service.AuditService.class,
        com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox.class, CompanyAuthorizationService.class,
        com.sanigest.company.service.SubscriptionAccessService.class, CompanyRoleDelegationPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ClockConfig.class,
    ConfiguredInvitationEncryptionKeyProvider.class, InvitationTokenEncryptionService.class,
    CompanyInvitationOutboxIntegrationTest.FailureInjection.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyInvitationOutboxIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    /** Key provider and outbox that can be forced to fail. */
    @TestConfiguration
    static class FailureInjection {
        static final AtomicBoolean FAIL_ENCRYPTION = new AtomicBoolean();
        static final AtomicBoolean FAIL_SERIALIZATION = new AtomicBoolean();

        @Bean
        @Primary
        InvitationEncryptionKeyProvider switchableKeys(ConfiguredInvitationEncryptionKeyProvider real) {
            return new InvitationEncryptionKeyProvider() {
                @Override
                public InvitationEncryptionKey activeKey() {
                    if (FAIL_ENCRYPTION.get()) {
                        throw new IllegalStateException("key unavailable (injected failure)");
                    }
                    return real.activeKey();
                }

                @Override
                public Optional<InvitationEncryptionKey> findKey(String keyId) {
                    return real.findKey(keyId);
                }
            };
        }

        @Bean
        OutboxWriter switchableWriter(DataSource dataSource, Clock clock) {
            var mapper = JsonMapper.builder().build();
            return new OutboxWriter(new OutboxRepository(JdbcClient.create(dataSource)), mapper, clock) {
                @Override
                public void append(OutboxMessage message) {
                    if (FAIL_SERIALIZATION.get()) {
                        throw new IllegalStateException("Could not serialize the event (injected failure)");
                    }
                    super.append(message);
                }
            };
        }
    }

    @Autowired private CompanyInvitationService service;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private CompanyInvitationRepository invitations;
    @Autowired private InvitationTokenGenerator tokens;
    @Autowired private ConfiguredInvitationEncryptionKeyProvider keys;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ApplicationContext context;

    @AfterEach
    void resetFailures() {
        FailureInjection.FAIL_ENCRYPTION.set(false);
        FailureInjection.FAIL_SERIALIZATION.set(false);
        jdbc.execute("DROP TRIGGER IF EXISTS reject_insert ON outbox_events");
        jdbc.execute("DROP TRIGGER IF EXISTS reject_insert ON company_invitations");
        jdbc.execute("DROP FUNCTION IF EXISTS reject_insert()");
    }

    // --- TC-01 ---

    @Test
    void tc01_invitationAndEventAreCommittedTogether() {
        var actor = actor();
        var company = companyWith(actor);

        var result = service.createInvitation(command(company, "Destino@Example.com", CompanyRole.CASHIER), actor);

        // Read with JDBC, outside any transaction of the service.
        var row = jdbc.queryForMap("SELECT * FROM outbox_events WHERE aggregate_id = ?", result.invitationId().toString());
        assertEquals("PENDING", row.get("status"));
        assertEquals(0, ((Number) row.get("attempts")).intValue());
        assertEquals("COMPANY_INVITATION", row.get("aggregate_type"));
        assertEquals("company.invitation.created", row.get("event_type"));
        assertEquals(1, ((Number) row.get("event_version")).intValue());
        assertEquals("company.invitation.delivery.v1", row.get("topic"));
        assertEquals(result.invitationId().toString(), row.get("partition_key"));
        assertNull(row.get("published_at"));
        assertEquals("object", jdbc.queryForObject("SELECT jsonb_typeof(payload) FROM outbox_events WHERE id = ?",
            String.class, row.get("id")));

        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE id = ?", String.class, row.get("id"));
        var event = InvitationOutboxTestSupport.readAsConsumer(payload);
        assertEquals(row.get("id"), event.eventId());
        assertEquals(result.invitationId(), event.data().invitationId());
        assertEquals(company.getId(), event.data().companyId());
        assertEquals("Empresa", event.data().companyName());
        assertEquals("destino@example.com", event.data().recipientEmail());
        assertEquals("CASHIER", event.data().role());
        assertEquals(actor.userId(), event.data().invitedBy());
        assertEquals(result.expiresAt(), event.data().expiresAt());

        // Shape of the contract: an object, dates in ISO-8601 and nothing beyond the documented properties.
        var json = JsonMapper.builder().build().readTree(payload);
        assertEquals(Set.of("eventId", "eventType", "eventVersion", "occurredAt", "aggregateType", "aggregateId", "data",
            "protectedToken"), Set.copyOf(json.propertyNames()));
        assertEquals(Set.of("algorithm", "keyId", "nonce", "ciphertext"), Set.copyOf(json.get("protectedToken").propertyNames()));
        assertEquals(event.data().expiresAt().toString(), json.get("data").get("expiresAt").asString());

        String raw = InvitationOutboxTestSupport.decryptAsConsumer(keys, event);
        String storedHash = jdbc.queryForObject("SELECT token_hash FROM company_invitations WHERE id = ?", String.class,
            result.invitationId());
        assertEquals(tokens.hash(raw), storedHash);
        assertFalse(payload.contains(raw), "The token does not appear in plaintext");
    }

    // --- TC-02 ---

    @Test
    void tc02_outboxFailureRollsBackTheInvitation() {
        var actor = actor();
        var company = companyWith(actor);
        rejectInsertsInto("outbox_events");

        assertThrows(RuntimeException.class,
            () -> service.createInvitation(command(company, "x@example.com", CompanyRole.VIEWER), actor));

        assertEquals(0, invitationCount(company));
        assertEquals(0, eventCount(company));
    }

    // --- TC-03 ---

    @Test
    void tc03_invitationFailureLeavesNoOrphanEvent() {
        var actor = actor();
        var company = companyWith(actor);
        rejectInsertsInto("company_invitations");

        assertThrows(RuntimeException.class,
            () -> service.createInvitation(command(company, "x@example.com", CompanyRole.VIEWER), actor));

        assertEquals(0, invitationCount(company));
        assertEquals(0, eventCount(company));
        assertEquals(0, orphanEvents());
    }

    // --- TC-04 ---

    @Test
    void tc04_encryptionFailureRollsBackEverything() {
        var actor = actor();
        var company = companyWith(actor);
        FailureInjection.FAIL_ENCRYPTION.set(true);

        var exception = assertThrows(ServiceException.class,
            () -> service.createInvitation(command(company, "x@example.com", CompanyRole.VIEWER), actor));

        assertEquals(ErrorCode.INTERNAL, exception.getCode());
        assertEquals(0, invitationCount(company));
        assertEquals(0, eventCount(company));
    }

    // --- TC-05 ---

    @Test
    void tc05_serializationFailureRollsBackEverything() {
        var actor = actor();
        var company = companyWith(actor);
        FailureInjection.FAIL_SERIALIZATION.set(true);

        assertThrows(IllegalStateException.class,
            () -> service.createInvitation(command(company, "x@example.com", CompanyRole.VIEWER), actor));

        assertEquals(0, invitationCount(company));
        assertEquals(0, eventCount(company));
    }

    // --- TC-06 ---

    @Test
    void tc06_expiringPreviousInvitationIsCommittedWithTheNewInvitationAndEvent() {
        var actor = actor();
        var company = companyWith(actor);
        var overdue = overduePending(company, "vencida@example.com", actor);

        var result = service.createInvitation(command(company, "vencida@example.com", CompanyRole.VIEWER), actor);

        assertEquals("EXPIRED", status(overdue.getId()));
        assertEquals("PENDING", status(result.invitationId()));
        assertEquals(2, invitationCount(company));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class,
            result.invitationId().toString()));
        assertEquals(1, eventCount(company), "The previous invitation (created outside the use case) has no event");
    }

    @Test
    void tc06b_outboxFailureAlsoRevertsTheExpirationOfThePreviousInvitation() {
        var actor = actor();
        var company = companyWith(actor);
        var overdue = overduePending(company, "vencida@example.com", actor);
        rejectInsertsInto("outbox_events");

        assertThrows(RuntimeException.class,
            () -> service.createInvitation(command(company, "vencida@example.com", CompanyRole.VIEWER), actor));

        assertEquals("PENDING", status(overdue.getId()));
        assertEquals(0L, jdbc.queryForObject("SELECT version FROM company_invitations WHERE id = ?", Long.class, overdue.getId()));
        assertEquals(1, invitationCount(company));
        assertEquals(0, eventCount(company));
    }

    // --- TC-07 ---

    @Test
    void tc07_concurrentCreationsProduceOneInvitationAndOneEvent() throws Exception {
        var actor = actor();
        var company = companyWith(actor);
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> competitor = new TransactionTemplate(transactionManager).execute(status -> {
                service.createInvitation(command(company, "carrera@example.com", CompanyRole.VIEWER), actor);
                Future<?> second = executor.submit(
                    () -> service.createInvitation(command(company, "carrera@example.com", CompanyRole.BILLER), actor));
                awaitBlockedTransaction();
                return second;
            });
            var exception = assertThrows(ExecutionException.class, () -> competitor.get(30, TimeUnit.SECONDS));
            assertEquals(ErrorCode.ALREADY_EXISTS,
                assertInstanceOf(ServiceException.class, exception.getCause()).getCode());
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, invitationCount(company));
        assertEquals(1, eventCount(company));
        assertEquals(0, orphanEvents());
    }

    // --- TC-08 ---

    @Test
    void tc08_creationDoesNotNeedKafka() {
        // There is no broker or messaging components in the context.
        assertEquals(0, context.getBeanNamesForType(MessagingService.class).length);
        assertTrue(Arrays.stream(context.getBeanDefinitionNames())
            .map(context::getType)
            .noneMatch(type -> type != null && type.getName().startsWith("org.apache.kafka")));

        var actor = actor();
        var company = companyWith(actor);
        var result = service.createInvitation(command(company, "sin-kafka@example.com", CompanyRole.VIEWER), actor);

        assertEquals("PENDING", status(result.invitationId()));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class,
            result.invitationId().toString()));
        assertEquals(0, jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE aggregate_id = ?", Integer.class,
            result.invitationId().toString()));
    }

    // --- TC-09 ---

    @Test
    void tc09_onlyProtectedSecretsArePersistedOrReturned() {
        var actor = actor();
        var company = companyWith(actor);

        CreatedCompanyInvitation result = service.createInvitation(command(company, "seguro@example.com", CompanyRole.VIEWER), actor);

        String invitationRow = jdbc.queryForObject("SELECT i::text FROM company_invitations i WHERE id = ?", String.class,
            result.invitationId());
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ?", String.class,
            result.invitationId().toString());
        var event = InvitationOutboxTestSupport.readAsConsumer(payload);
        String raw = InvitationOutboxTestSupport.decryptAsConsumer(keys, event);
        String hash = tokens.hash(raw);
        String property = InvitationOutboxTestSupport.TEST_KEY_PROPERTY;
        String keyBase64 = property.substring(property.indexOf('=') + 1);

        // Invitation: only the hash.
        assertTrue(invitationRow.contains(hash));
        assertFalse(invitationRow.contains(raw));
        // Event: encrypted secret; never the token, the hash or the key.
        assertEquals("AES-256-GCM", event.protectedToken().algorithm());
        assertEquals("test-key-v1", event.protectedToken().keyId());
        assertFalse(payload.contains(raw));
        assertFalse(payload.contains(hash));
        assertFalse(payload.contains(keyBase64));
        // No table contains the token in clear text.
        for (String table : new String[] {"companies", "company_memberships", "company_invitations", "outbox_events"}) {
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table + " t WHERE t::text LIKE ?", Integer.class,
                "%" + raw + "%"), table);
        }
        // The result carries no secret material.
        assertFalse(result.toString().contains(raw));
        assertTrue(Arrays.stream(CreatedCompanyInvitation.class.getRecordComponents())
            .noneMatch(recordComponent -> recordComponent.getName().toLowerCase()
                .contains("token") || recordComponent.getName().toLowerCase().contains("hash")));
    }

    // --- Utilities ---

    private void rejectInsertsInto(String table) {
        jdbc.execute("""
            CREATE OR REPLACE FUNCTION reject_insert() RETURNS trigger AS $$
            BEGIN
                RAISE EXCEPTION 'insert rejected by test';
            END $$ LANGUAGE plpgsql""");
        jdbc.execute("CREATE TRIGGER reject_insert BEFORE INSERT ON " + table + " FOR EACH ROW EXECUTE FUNCTION reject_insert()");
    }

    private void awaitBlockedTransaction() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        fail("The concurrent transaction did not get to block");
    }

    private static CurrentUserIdentity actor() {
        UUID id = UUID.randomUUID();
        return new CurrentUserIdentity(id, "actor-" + id + "@example.com", true);
    }

    private Company companyWith(CurrentUserIdentity actor) {
        var company = companies.saveAndFlush(new Company("Empresa", "Empresa SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, actor.userId(), CompanyRole.OWNER));
        return company;
    }

    private static CreateCompanyInvitationCommand command(Company company, String email, CompanyRole role) {
        return new CreateCompanyInvitationCommand(company.getId(), email, role);
    }

    private CompanyInvitation overduePending(Company company, String email, CurrentUserIdentity actor) {
        Instant now = Instant.now();
        return invitations.saveAndFlush(new CompanyInvitation(company, email, CompanyRole.VIEWER,
            tokens.generate().tokenHash(), actor.userId(), now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1))));
    }

    private String status(UUID invitationId) {
        return jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class, invitationId);
    }

    private int invitationCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE company_id = ?", Integer.class, company.getId());
    }

    /** The company's events (according to the payload, without depending on the invitation existing). */
    private int eventCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE (payload->'data'->>'companyId')::bigint = ?",
            Integer.class, company.getId());
    }

    private int orphanEvents() {
        return jdbc.queryForObject("""
            SELECT count(*) FROM outbox_events o
            WHERE o.aggregate_type = 'COMPANY_INVITATION'
              AND NOT EXISTS (SELECT 1 FROM company_invitations i WHERE i.id::text = o.aggregate_id)""", Integer.class);
    }
}
