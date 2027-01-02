package com.sanigest.company.messaging;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.InvitationOutboxTestSupport;
import com.sanigest.company.support.MutableClock;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.outbox.worker.OutboxRelay;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * An invitation's event from the use case to a real Kafka (Testcontainers), published by libraries/outbox. The rounds are
 * launched manually to control each step. The consumer only exists in this test.
 */
@Testcontainers
@DataJpaTest(properties = {
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY,
    // Turned on, but its own first round never arrives: the test launches them.
    "sanigest.outbox.enabled=true",
    "sanigest.outbox.poll-interval=1h",
    "sanigest.outbox.max-attempts=5",
    "sanigest.outbox.lease-duration=30s",
    "sanigest.outbox.publish-timeout=8s",
    "sanigest.outbox.initial-backoff=1s",
    "sanigest.outbox.max-backoff=5s",
    "sanigest.outbox.kafka.request-timeout=2s",
    "sanigest.outbox.kafka.delivery-timeout=4s",
    "sanigest.outbox.kafka.max-block=2s"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({
    CompanyInvitationService.class, com.sanigest.company.service.AuditService.class,
        com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox.class, CompanyAuthorizationService.class,
        com.sanigest.company.service.SubscriptionAccessService.class, CompanyRoleDelegationPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ConfiguredInvitationEncryptionKeyProvider.class,
    InvitationTokenEncryptionService.class, InvitationPublishingIntegrationTest.Beans.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class InvitationPublishingIntegrationTest {

    static final String TOPIC = "company.invitation.delivery.v1";
    static final String TEST_KEY_BASE64 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    static final Duration WAIT = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofSeconds(5);
    static final ObjectMapper JSON = new ObjectMapper();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("sanigest.outbox.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void createTopic() throws Exception {
        // Same as kafka-init in Docker Compose: explicit topic, not auto-created.
        try (var admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get(30, TimeUnit.SECONDS);
        }
    }

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @TestConfiguration
    static class Beans {
        @Bean
        MutableClock clock() {
            return new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));
        }
    }

    @Autowired private CompanyInvitationService invitations;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private InvitationTokenGenerator tokens;
    @Autowired private ConfiguredInvitationEncryptionKeyProvider keys;
    @Autowired private OutboxRelay publisher;
    @Autowired private MutableClock clock;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void realTime() {
        clock.set(Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    // --- TC-01 ---------------------------------------------------------------------------------------------

    @Test
    void tc01_publishesToKafkaWithOriginalKeyEventIdAndPayload() throws Exception {
        CreatedCompanyInvitation invitation = invite("destino@example.com");
        UUID eventId = eventIdOf(invitation);
        String storedPayload = payloadOf(eventId);

        publishRound();
        awaitStatus(eventId, "PUBLISHED");

        List<ConsumerRecord<String, String>> records = consume(eventId, 1);
        ConsumerRecord<String, String> record = records.getFirst();
        assertEquals(TOPIC, record.topic());
        assertEquals(invitation.invitationId().toString(), record.key(), "partition key = invitationId");
        assertEquals(eventId.toString(), header(record), "original eventId in the header");
        JsonNode value = JSON.readTree(record.value());
        assertEquals(eventId.toString(), value.get("eventId").asText(), "original eventId in the payload");
        // Same JSON as the stored one (compared as a tree: jsonb normalizes spaces and key order).
        assertEquals(JSON.readTree(storedPayload), value);
        var event = InvitationOutboxTestSupport.readAsConsumer(record.value());
        assertEquals("company.invitation.created", event.eventType());
        assertEquals(1, event.eventVersion());

        Map<String, Object> row = jdbc.queryForMap("SELECT status, published_at, claim_id, attempts FROM outbox_events WHERE id = ?", eventId);
        assertEquals("PUBLISHED", row.get("status"));
        assertNotNull(row.get("published_at"));
        assertNull(row.get("claim_id"));
        assertEquals(1, row.get("attempts"));
    }

    // --- TC-02 and TC-03 -------------------------------------------------------------------------------------

    @Test
    void tc02_tc03_brokerOutageSchedulesRetryAndRecoveryPublishes() throws Exception {
        // Ensures that the producer exists and has metadata before the outage.
        warmUpProducer();
        CreatedCompanyInvitation invitation = invite("caida@example.com");
        UUID eventId = eventIdOf(invitation);
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            publishRound();
            awaitStatus(eventId, "PENDING", row -> row.get("last_error") != null);

            Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, attempts, last_error, next_attempt_at, claim_id FROM outbox_events WHERE id = ?", eventId);
            assertEquals("PENDING", row.get("status"), "it is not marked PUBLISHED without confirmation");
            assertEquals(1, row.get("attempts"));
            assertNull(row.get("claim_id"), "lease released");
            String error = (String) row.get("last_error");
            assertTrue(error.startsWith("KAFKA:") || error.equals("PUBLISH_TIMEOUT"), error);
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE id = ?", Integer.class,
                invitation.invitationId()), "the invitation stays recorded");
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        // TC-03: Kafka comes back; the backoff ends and the next attempt publishes.
        awaitTrue(() -> {
            if ("PENDING".equals(status(eventId))) {
                clock.advance(MAX_BACKOFF); // the backoff ends without waiting in real time
                publishRound();
            }
            return "PUBLISHED".equals(status(eventId));
        }, "the event is published after Kafka recovers");

        assertTrue(jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE id = ?", Integer.class, eventId) >= 2,
            "the failed attempt counts; the same event is retried");
        assertNull(jdbc.queryForObject("SELECT last_error FROM outbox_events WHERE id = ?", String.class, eventId));
        assertFalse(consume(eventId, 1).isEmpty());
    }

    // --- TC-04 ---------------------------------------------------------------------------------------------

    @Test
    void tc04_crashAfterKafkaAckRepublishesWithSameEventId() throws Exception {
        CreatedCompanyInvitation invitation = invite("duplicado@example.com");
        UUID eventId = eventIdOf(invitation);
        publishRound();
        assertEquals(1, consume(eventId, 1).size(), "Kafka already received the event");
        // As if the process had died before recording it: still claimed, with an expired lease.
        jdbc.update("UPDATE outbox_events SET status = 'PROCESSING', published_at = NULL, claim_id = gen_random_uuid(), "
            + "locked_by = 'dead-worker', locked_until = now() - interval '1 minute' WHERE id = ?", eventId);

        publishRound();
        awaitStatus(eventId, "PUBLISHED");

        List<ConsumerRecord<String, String>> copies = consume(eventId, 2);
        assertEquals(2, copies.size(), "at-least-once: two copies");
        for (var copy : copies) {
            assertEquals(eventId.toString(), header(copy));
            assertEquals(eventId.toString(), JSON.readTree(copy.value()).get("eventId").asText());
            assertEquals(invitation.invitationId().toString(), copy.key());
        }
        assertEquals(copies.get(0).value(), copies.get(1).value(), "identical copies: the consumer deduplicates by eventId");
        assertEquals(2, jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE id = ?", Integer.class, eventId));
    }

    // --- TC-05 ---------------------------------------------------------------------------------------------

    @Test
    void tc05_publishedMessageCarriesOnlyEncryptedToken() throws Exception {
        CreatedCompanyInvitation invitation = invite("secreto@example.com");
        UUID eventId = eventIdOf(invitation);
        String storedPayload = payloadOf(eventId);

        publishRound();
        awaitStatus(eventId, "PUBLISHED");
        ConsumerRecord<String, String> record = consume(eventId, 1).getFirst();
        String value = record.value();

        // No double serialization: the value is a JSON object, not an escaped JSON string.
        assertTrue(value.startsWith("{"));
        assertTrue(JSON.readTree(value).isObject());
        assertFalse(value.contains("\\\"eventId\\\""));

        var event = InvitationOutboxTestSupport.readAsConsumer(value);
        // The authorized consumer decrypts with the authenticated metadata (AAD) intact.
        String rawToken = InvitationOutboxTestSupport.decryptAsConsumer(keys, event);
        assertEquals(tokens.hash(rawToken), jdbc.queryForObject(
            "SELECT token_hash FROM company_invitations WHERE id = ?", String.class, invitation.invitationId()));
        assertFalse(value.contains(rawToken), "no plaintext token");
        assertFalse(value.contains(TEST_KEY_BASE64), "no key");
        assertFalse(value.contains(tokens.hash(rawToken)), "no token hash");
        // The ciphertext travels as it was stored: neither a new nonce nor re-encrypted.
        JsonNode stored = JSON.readTree(storedPayload).get("protectedToken");
        assertEquals(stored, JSON.readTree(value).get("protectedToken"));
        assertEquals("AES-256-GCM", event.protectedToken().algorithm());
    }

    // --- TC-06 ---------------------------------------------------------------------------------------------

    @Test
    void tc06_invitationCreationWorksWithPublisherIdleAndPublishesLater() throws Exception {
        // No round has run yet: equivalent to sanigest.outbox.enabled=false.
        CreatedCompanyInvitation invitation = invite("regresion@example.com");
        UUID eventId = eventIdOf(invitation);
        assertEquals("PENDING", status(eventId));
        assertEquals(0, jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE id = ?", Integer.class, eventId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE id = ?", Integer.class, invitation.invitationId()));

        publishRound(); // "enabling" the processing
        awaitStatus(eventId, "PUBLISHED");
        assertEquals(1, consume(eventId, 1).size());
    }

    // --- Utilities ----------------------------------------------------------------------------------------

    private CreatedCompanyInvitation invite(String email) {
        UUID actorId = UUID.randomUUID();
        var actor = new CurrentUserIdentity(actorId, "actor-" + actorId + "@example.com", true);
        Company company = companies.saveAndFlush(new Company("Empresa", "Empresa SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, actorId, CompanyRole.OWNER));
        return invitations.createInvitation(new CreateCompanyInvitationCommand(company.getId(), email, CompanyRole.VIEWER), actor);
    }

    private void warmUpProducer() {
        UUID eventId = eventIdOf(invite("warm-up@example.com"));
        publishRound();
        awaitStatus(eventId, "PUBLISHED");
    }

    private void publishRound() {
        publisher.publishAvailableEvents();
    }

    private UUID eventIdOf(CreatedCompanyInvitation invitation) {
        return jdbc.queryForObject("SELECT id FROM outbox_events WHERE aggregate_id = ?", UUID.class,
            invitation.invitationId().toString());
    }

    private String payloadOf(UUID eventId) {
        return jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE id = ?", String.class, eventId);
    }

    private String status(UUID eventId) {
        return jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, eventId);
    }

    private void awaitStatus(UUID eventId, String expected) {
        awaitStatus(eventId, expected, row -> true);
    }

    private void awaitStatus(UUID eventId, String expected, java.util.function.Predicate<Map<String, Object>> extra) {
        awaitTrue(() -> {
            var row = jdbc.queryForMap("SELECT status, last_error FROM outbox_events WHERE id = ?", eventId);
            return expected.equals(row.get("status")) && extra.test(row);
        }, "status " + expected + " for " + eventId);
    }

    private static void awaitTrue(BooleanSupplier condition, String description) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("Timeout waiting for: " + description);
            }
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
    }

    /** Reads the topic from the beginning until it finds {@code expected} messages of the event (or the wait runs out). */
    private static List<ConsumerRecord<String, String>> consume(UUID eventId, int expected) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> matches = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of(TOPIC));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (matches.size() < expected && System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.headers().lastHeader(MessagingService.EVENT_ID_HEADER) != null
                        && eventId.toString().equals(header(record))) {
                        matches.add(record);
                    }
                }
            }
            // One more round to detect unexpected copies.
            for (var record : consumer.poll(Duration.ofSeconds(1))) {
                if (record.headers().lastHeader(MessagingService.EVENT_ID_HEADER) != null
                    && eventId.toString().equals(header(record))) {
                    matches.add(record);
                }
            }
        }
        return matches;
    }

    private static String header(ConsumerRecord<String, String> record) {
        return new String(record.headers().lastHeader(MessagingService.EVENT_ID_HEADER).value(), StandardCharsets.UTF_8);
    }
}
