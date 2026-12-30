package com.sanigest.company.e2e;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.config.KafkaConfiguration;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.service.OutboxClaimService;
import com.sanigest.company.service.OutboxEventService;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.mappers.OutboxPayloadSerializer;
import com.sanigest.company.messaging.OutboxPublisher;
import com.sanigest.company.policy.OutboxRetryPolicy;
import com.sanigest.company.service.OutboxStateService;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.InvitationOutboxTestSupport;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenFormat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * TC-08 (§39): Company Service → Outbox → Kafka → Notification Service, end to end and without test endpoints.
 * Company runs in this JVM with its real internal use case and Outbox Publisher; Notification Service runs from
 * its real Docker image, with {@code config-data/notification-service.yml}, against its own database.
 * Notification's checks are done through JDBC on its database.
 * <p>
 * It requires the built image: {@code docker compose build notification-service} and running with
 * {@code -Dsanigest.e2e.notification-image=sanigest-seminario-2-notification-service:latest}.
 */
@Testcontainers
@EnabledIfSystemProperty(named = "sanigest.e2e.notification-image", matches = ".+")
@DataJpaTest(properties = {
    "spring.jpa.hibernate.ddl-auto=create-drop",
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
    CompanyInvitationService.class, CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccess.class, CompanyRoleDelegationPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ConfiguredInvitationEncryptionKeyProvider.class,
    InvitationTokenEncryptionService.class, OutboxEventService.class, com.sanigest.company.service.InvitationDeliveryOutbox.class, com.sanigest.company.service.AuditTrail.class, OutboxPayloadSerializer.class,
    OutboxClaimService.class, OutboxStateService.class, OutboxMetrics.class, OutboxRetryPolicy.class,
    OutboxPublisher.class, KafkaConfiguration.class, CompanyToNotificationE2ETest.Beans.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyToNotificationE2ETest {

    static final String TOPIC = "company.invitation.delivery.v1";
    static final String RECIPIENT = "destino.e2e@example.com";
    static final ObjectMapper JSON = new ObjectMapper();
    static final String TEST_KEY = InvitationOutboxTestSupport.TEST_KEY_PROPERTY.substring(
        InvitationOutboxTestSupport.TEST_KEY_PROPERTY.indexOf('=') + 1);
    static final String TEST_KEY_ID = InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY.substring(
        InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY.indexOf('=') + 1);
    /** Generated on each run: there are no versioned credentials. */
    static final String NOTIFICATION_DB_PASSWORD = UUID.randomUUID().toString();

    static final Network NETWORK = Network.newNetwork();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer COMPANY_DB = new PostgreSQLContainer("postgres:17");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1")
        .withNetwork(NETWORK).withNetworkAliases("kafka").withListener("kafka:19092");

    @Container
    static final PostgreSQLContainer NOTIFICATION_DB = new PostgreSQLContainer("postgres:17")
        .withNetwork(NETWORK).withNetworkAliases("notification-db")
        .withDatabaseName("sanigest_notification").withUsername("notification_service")
        .withPassword(NOTIFICATION_DB_PASSWORD);

    static GenericContainer<?> notification;

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("company.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void startNotificationService() throws Exception {
        // Same as kafka-init: the topic exists before the consumer subscribes.
        try (var admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get(30, TimeUnit.SECONDS);
        }
        Path config = Path.of("../../config-data/notification-service.yml").toAbsolutePath().normalize();
        notification = new GenericContainer<>(System.getProperty("sanigest.e2e.notification-image"))
            .withNetwork(NETWORK)
            .withExposedPorts(8085)
            .withCopyFileToContainer(MountableFile.forHostPath(config), "/config/notification-service.yml")
            // Without Config Server or Eureka: the same versioned configuration, loaded as a file instead of
            // application.yml (which only imports Config Server and sets name and port).
            .withEnv("SPRING_CONFIG_LOCATION", "file:/config/notification-service.yml")
            .withEnv("SPRING_APPLICATION_NAME", "notification-service")
            .withEnv("SERVER_PORT", "8085")
            .withEnv("SPRING_CLOUD_CONFIG_ENABLED", "false")
            .withEnv("EUREKA_CLIENT_ENABLED", "false")
            .withEnv("NOTIFICATION_DB_URL", "jdbc:postgresql://notification-db:5432/sanigest_notification")
            .withEnv("NOTIFICATION_DB_USERNAME", "notification_service")
            .withEnv("NOTIFICATION_DB_PASSWORD", NOTIFICATION_DB_PASSWORD)
            .withEnv("KAFKA_BOOTSTRAP_SERVERS", "kafka:19092")
            .withEnv("COMPANY_INVITATION_DELIVERY_TOPIC", TOPIC)
            // Email and worker disabled (default values): nothing is sent. The host must still be in
            // allowed-smtp-hosts (CAPTURE validation on startup); on this network there is no "mailpit".
            .withEnv("NOTIFICATION_SMTP_HOST", "mailpit")
            // Decryption enabled with the same TEST ONLY key that Company Service encrypts with: readiness (which
            // includes invitationDecryption) is only 200 if Notification Service loads that key correctly.
            .withEnv("NOTIFICATION_INVITATION_DECRYPTION_ENABLED", "true")
            .withEnv("INVITATION_ENCRYPTION_KEY_ID", TEST_KEY_ID)
            .withEnv("INVITATION_ENCRYPTION_KEY", TEST_KEY)
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(8085).forStatusCode(200)
                .withStartupTimeout(Duration.ofMinutes(3)));
        notification.start();
    }

    @AfterAll
    static void stopNotificationService() {
        if (notification != null) notification.stop();
    }

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @TestConfiguration
    static class Beans {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Autowired private CompanyInvitationService invitations;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private ConfiguredInvitationEncryptionKeyProvider keys;
    @Autowired private InvitationTokenGenerator tokens;
    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void tc08InvitationFlowsFromCompanyServiceToNotificationService() throws Exception {
        UUID ownerId = UUID.randomUUID();
        var owner = new CurrentUserIdentity(ownerId, "owner-" + ownerId + "@example.com", true);
        Company company = companies.saveAndFlush(new Company("Empresa E2E", "Empresa E2E SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, ownerId, CompanyRole.OWNER));

        // 1. Company Service's internal use case (the same one the real endpoint/gRPC uses).
        CreatedCompanyInvitation invitation = invitations.createInvitation(
            new CreateCompanyInvitationCommand(company.getId(), RECIPIENT, CompanyRole.CASHIER), owner);
        UUID eventId = jdbc.queryForObject("SELECT id FROM outbox_events WHERE aggregate_id = ?", UUID.class,
            invitation.invitationId().toString());

        // 2. Real Outbox Publisher.
        publisher.publishAvailableEvents();
        await("OutboxEvent PUBLISHED", () -> "PUBLISHED".equals(
            jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, eventId))
            && publisher.inFlight() == 0);

        // 3. Notification Service consumes and persists.
        await("InboxEvent PROCESSED", () -> "PROCESSED".equals(notificationQuery(
            "SELECT status FROM inbox_events WHERE event_id = '" + eventId + "'")));

        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
            invitation.invitationId()), "CompanyInvitation existe");
        assertEquals("PENDING", notificationQuery("SELECT status FROM notifications WHERE source_event_id = '" + eventId + "'"));
        assertEquals(RECIPIENT, notificationQuery("SELECT recipient FROM notifications WHERE source_event_id = '" + eventId + "'"));
        assertEquals("1", notificationQuery("SELECT count(*) FROM notifications"));
        assertNull(notificationQuery("SELECT sent_at FROM notifications WHERE source_event_id = '" + eventId + "'"),
            "no se envió ningún correo");
        assertEquals("0", notificationQuery("SELECT attempts FROM notifications"));

        // 4. The payload keeps the protected material as is: with the TEST ONLY key and the same contract that
        //    Notification Service's decryption uses (decryptToBytes + format) a token is recovered whose hash
        //    matches the one stored by Company Service. The container exposes no decryption endpoints.
        JsonNode protectedData = JSON.readTree(notificationQuery(
            "SELECT p.protected_data::text FROM notification_payloads p JOIN notifications n ON n.id = p.notification_id"));
        JsonNode t = protectedData.get("token");
        JsonNode aad = protectedData.get("aad");
        String outboxCiphertext = jdbc.queryForObject(
            "SELECT payload::jsonb->'protectedToken'->>'ciphertext' FROM outbox_events WHERE id = ?", String.class, eventId);
        assertEquals(outboxCiphertext, t.get("ciphertext").asText(), "ciphertext sin modificar");
        var token = new EncryptedInvitationToken(t.get("algorithm").asText(), t.get("keyId").asText(),
            t.get("nonce").asText(), t.get("ciphertext").asText());
        var context = new InvitationEncryptionContext(UUID.fromString(aad.get("eventId").asText()),
            UUID.fromString(aad.get("invitationId").asText()), aad.get("companyId").asLong(),
            aad.get("recipientEmail").asText(), aad.get("eventType").asText(), aad.get("eventVersion").asInt(),
            aad.get("role").asText(), Instant.parse(aad.get("expiresAt").asText()));
        byte[] recovered = InvitationTokenCipher.decryptToBytes(keys.findKey(token.keyId()).orElseThrow().key(), token, context);
        assertTrue(InvitationTokenFormat.isWellFormed(recovered), "formato aceptado por Notification Service");
        String rawToken = new String(recovered, java.nio.charset.StandardCharsets.US_ASCII);
        String storedHash = jdbc.queryForObject("SELECT token_hash FROM company_invitations WHERE id = ?", String.class,
            invitation.invitationId());
        assertTrue(tokens.matches(rawToken, storedHash), "el token protegido corresponde a la invitación");

        // 5. No side effects: no new membership; the token does not appear in clear text in the Notification DB.
        assertEquals(1, memberships.count(), "solo la membresía OWNER previa");
        assertEquals("0", notificationQuery("""
            SELECT (SELECT count(*) FROM inbox_events t WHERE t::text LIKE '%%%1$s%%')
                 + (SELECT count(*) FROM notifications t WHERE t::text LIKE '%%%1$s%%')
                 + (SELECT count(*) FROM notification_payloads t WHERE t::text LIKE '%%%1$s%%')
                 + (SELECT count(*) FROM rejected_kafka_messages t WHERE t::text LIKE '%%%1$s%%')
            """.formatted(rawToken)));

        // 6. Notification Service logs without email, token, hash, key or encrypted material.
        String logs = notification.getLogs();
        assertTrue(logs.contains(eventId.toString()), "el procesamiento quedó registrado por eventId");
        assertTrue(logs.contains("Descifrado de invitaciones disponible"), "clave de descifrado cargada");
        for (String sensitive : List.of(RECIPIENT, rawToken, storedHash, outboxCiphertext, t.get("nonce").asText(), TEST_KEY)) {
            assertFalse(logs.contains(sensitive), "dato sensible en logs de Notification Service");
        }
    }

    private static String notificationQuery(String sql) throws Exception {
        try (var c = DriverManager.getConnection(NOTIFICATION_DB.getJdbcUrl(), "notification_service", NOTIFICATION_DB_PASSWORD);
             var s = c.createStatement(); var rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    interface Check {
        boolean ok() throws Exception;
    }

    private static void await(String what, Check check) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (!check.ok()) {
            if (System.nanoTime() > deadline) fail("no se alcanzó: " + what);
            Thread.sleep(200);
        }
    }
}
