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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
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
 * §38: full flow Company Service → Outbox → Kafka → Inbox → Notification → Delivery Worker → Mailpit, without test
 * endpoints. Company runs in this JVM with its real use case and Outbox Publisher; Notification Service runs from its
 * real Docker image with {@code config-data/notification-service.yml}, the worker enabled and, as its only SMTP, an
 * ephemeral Mailpit on the test's network (alias {@code mailpit}, no relay, no published SMTP ports).
 * Dummy recipient at example.com; encryption key for TESTS ONLY.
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
    OutboxPublisher.class, KafkaConfiguration.class, CompanyInvitationDeliveryE2ETest.Beans.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class CompanyInvitationDeliveryE2ETest {

    static final String TOPIC = "company.invitation.delivery.v1";
    static final String RECIPIENT = "invitado.delivery.e2e@example.com";
    static final String NOTIFICATION_GROUP = "sanigest-notification-service-v1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final Pattern TOKEN_IN_LINK = Pattern.compile("[#&]token=([A-Za-z0-9_-]{43})");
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

    /** Only the API/UI (8025) is published to the host for inspection; the SMTP (1025) is only reachable on the network. */
    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:latest")
        .withNetwork(NETWORK).withNetworkAliases("mailpit")
        .withExposedPorts(8025)
        .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200));

    static GenericContainer<?> notification;
    final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("company.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void startNotificationService() throws Exception {
        try (var admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get(30, TimeUnit.SECONDS);
        }
        Path config = Path.of("../../config-data/notification-service.yml").toAbsolutePath().normalize();
        notification = new GenericContainer<>(System.getProperty("sanigest.e2e.notification-image"))
            .withNetwork(NETWORK)
            .withExposedPorts(8085)
            .withCopyFileToContainer(MountableFile.forHostPath(config), "/config/notification-service.yml")
            .withEnv("SPRING_CONFIG_LOCATION", "file:/config/notification-service.yml")
            .withEnv("SPRING_APPLICATION_NAME", "notification-service")
            .withEnv("SERVER_PORT", "8085")
            .withEnv("SPRING_CLOUD_CONFIG_ENABLED", "false")
            .withEnv("NOTIFICATION_DB_URL", "jdbc:postgresql://notification-db:5432/sanigest_notification")
            .withEnv("NOTIFICATION_DB_USERNAME", "notification_service")
            .withEnv("NOTIFICATION_DB_PASSWORD", NOTIFICATION_DB_PASSWORD)
            .withEnv("KAFKA_BOOTSTRAP_SERVERS", "kafka:19092")
            .withEnv("COMPANY_INVITATION_DELIVERY_TOPIC", TOPIC)
            // Only SMTP: this network's ephemeral Mailpit (allowed by allowed-smtp-hosts in CAPTURE mode).
            .withEnv("NOTIFICATION_MAIL_ENABLED", "true")
            .withEnv("NOTIFICATION_SMTP_HOST", "mailpit")
            .withEnv("NOTIFICATION_DELIVERY_ENABLED", "true")
            .withEnv("NOTIFICATION_DELIVERY_POLL_INTERVAL", "500ms")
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
    @Autowired private InvitationTokenGenerator tokens;
    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.sanigest.company.repository.CompanyInvitationRepository invitationRows;
    @Autowired private com.sanigest.company.service.InvitationDeliveryOutbox deliveryOutbox;
    @Autowired private org.springframework.transaction.support.TransactionTemplate tx;

    // First: it checks absolute offsets of the topic.
    @Test
    @org.junit.jupiter.api.Order(1)
    void invitationIsDeliveredFromCompanyServiceToMailpitExactlyOnce() throws Exception {
        UUID ownerId = UUID.randomUUID();
        var owner = new CurrentUserIdentity(ownerId, "owner-" + ownerId + "@example.com", true);
        Company company = companies.saveAndFlush(new Company("Empresa Entrega", "Empresa Entrega SRL", "123456780",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, ownerId, CompanyRole.OWNER));

        // 1. Company Service's real use case: invitation + OutboxEvent in the same transaction.
        CreatedCompanyInvitation invitation = invitations.createInvitation(
            new CreateCompanyInvitationCommand(company.getId(), RECIPIENT, CompanyRole.CASHIER), owner);
        UUID eventId = jdbc.queryForObject("SELECT id FROM outbox_events WHERE aggregate_id = ?", UUID.class,
            invitation.invitationId().toString());

        // 2. Real Outbox Publisher → Kafka.
        publisher.publishAvailableEvents();
        await("OutboxEvent PUBLISHED", () -> "PUBLISHED".equals(
            jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, eventId))
            && publisher.inFlight() == 0);

        // 3. Inbox → Notification; 4. Delivery Worker → Mailpit.
        String where = " FROM notifications WHERE source_event_id = '" + eventId + "'";
        await("InboxEvent PROCESSED", () -> "PROCESSED".equals(notificationQuery(
            "SELECT status FROM inbox_events WHERE event_id = '" + eventId + "'")));
        await("Notification SENT", () -> "SENT".equals(notificationQuery("SELECT status" + where)));

        assertEquals("1", notificationQuery("SELECT attempts" + where));
        assertNotNull(notificationQuery("SELECT sent_at" + where));
        assertNull(notificationQuery("SELECT claim_id" + where));
        String smtpMessageId = notificationQuery("SELECT smtp_message_id" + where);
        assertNotNull(smtpMessageId);
        assertEquals("0", notificationQuery("SELECT count(*) FROM notification_payloads WHERE protected_data IS NOT NULL"),
            "encrypted material removed after SMTP acceptance");

        // 5. Mailpit captured exactly one email for the recipient, with the recorded Message-ID.
        List<JsonNode> captured = awaitMessages(1);
        JsonNode summary = captured.get(0);
        assertEquals(smtpMessageId, "<" + summary.get("MessageID").asText() + ">");
        JsonNode message = mailpit("/api/v1/message/" + summary.get("ID").asText());
        assertEquals("notifications@sanigest.local", message.get("From").get("Address").asText());
        assertEquals("Has sido invitado a Empresa Entrega en SaniGest", message.get("Subject").asText());
        String text = message.get("Text").asText();
        String html = message.get("HTML").asText();
        assertTrue(text.contains("Empresa Entrega") && html.contains("Empresa Entrega"));
        assertTrue(text.contains("Cajero") && html.contains("Cajero"));
        assertTrue(text.contains("invitationId=" + invitation.invitationId()), "link with the invitation");

        // 6. The link's token corresponds to the hash stored by Company Service.
        var matcher = TOKEN_IN_LINK.matcher(text);
        assertTrue(matcher.find(), "link with a token");
        String linkToken = URLDecoder.decode(matcher.group(1), StandardCharsets.US_ASCII);
        String storedHash = jdbc.queryForObject("SELECT token_hash FROM company_invitations WHERE id = ?", String.class,
            invitation.invitationId());
        assertTrue(tokens.matches(linkToken, storedHash), "the link sent validates against the tokenHash");

        // 7. Company Service intact: the invitation is still PENDING (SENT ≠ accepted) and there are no new memberships.
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
            invitation.invitationId()));
        assertEquals(1, memberships.count(), "only the previous OWNER membership");

        // 8. Redelivery of the same Kafka record (identical key, value and headers): DUPLICATE, without another email.
        replayPublishedRecord(eventId);
        await("redelivery consumed by Notification Service", () -> committedOffsets() >= 2);
        TimeUnit.SECONDS.sleep(3); // several worker rounds
        assertEquals("1", notificationQuery("SELECT count(*) FROM notifications"));
        assertEquals("1", notificationQuery("SELECT count(*) FROM inbox_events"));
        assertEquals("SENT", notificationQuery("SELECT status" + where));
        assertEquals(1, messagesTo(RECIPIENT).size(), "a single email captured");

        // 9. Secrets absent from Notification's database and logs.
        assertEquals("0", notificationQuery("""
            SELECT (SELECT count(*) FROM inbox_events t WHERE t::text LIKE '%%%1$s%%')
                 + (SELECT count(*) FROM notifications t WHERE t::text LIKE '%%%1$s%%')
                 + (SELECT count(*) FROM notification_payloads t WHERE t::text LIKE '%%%1$s%%')
            """.formatted(linkToken)));
        String logs = notification.getLogs();
        for (String sensitive : List.of(RECIPIENT, linkToken, storedHash, TEST_KEY, "&token=", "<html")) {
            assertFalse(logs.contains(sensitive), "sensitive data in Notification Service logs");
        }
        assertFalse(logs.contains("DEBUG SMTP"), "no Jakarta Mail debugging");
    }

    /** Reads the record published by the Outbox and produces it again identically (it simulates a Kafka redelivery). */
    private void replayPublishedRecord(UUID eventId) throws Exception {
        Map<String, Object> consumerProps = Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
            ConsumerConfig.GROUP_ID_CONFIG, "e2e-replay-" + UUID.randomUUID(),
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        ConsumerRecord<byte[], byte[]> original = null;
        try (var consumer = new KafkaConsumer<byte[], byte[]>(consumerProps)) {
            consumer.subscribe(List.of(TOPIC));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (original == null && System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (new String(record.value(), StandardCharsets.UTF_8).contains(eventId.toString())) original = record;
                }
            }
        }
        assertNotNull(original, "original record in Kafka");
        Map<String, Object> producerProps = Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        try (var producer = new KafkaProducer<byte[], byte[]>(producerProps)) {
            producer.send(new ProducerRecord<>(TOPIC, original.partition(), original.key(), original.value(),
                original.headers())).get(30, TimeUnit.SECONDS);
        }
    }

    /**
     * End-to-end, out-of-order obsolescence: the invitation is revoked (terminal status + closing in the outbox, like
     * InvitationManagementService.revoke) and the closing reaches Notification Service BEFORE the delivery event.
     * The delivery is born CANCELLED, without storing the token, and no email reaches Mailpit.
     */
    @Test
    @org.junit.jupiter.api.Order(2)
    void aDeliveryArrivingAfterItsInvitationWasClosedIsNeverSent() throws Exception {
        String recipient = "revocada.delivery.e2e@example.com";
        UUID ownerId = UUID.randomUUID();
        var owner = new CurrentUserIdentity(ownerId, "owner-" + ownerId + "@example.com", true);
        Company company = companies.saveAndFlush(new Company("Empresa Cierre", "Empresa Cierre SRL", "123456781",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "cierre@example.com", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 2", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, ownerId, CompanyRole.OWNER));
        UUID invitationId = invitations.createInvitation(
            new CreateCompanyInvitationCommand(company.getId(), recipient, CompanyRole.CASHIER), owner).invitationId();
        tx.executeWithoutResult(status -> {
            var invitation = invitationRows.findByIdForUpdate(invitationId).orElseThrow();
            java.time.Instant now = java.time.Instant.now();
            invitation.markRevoked(ownerId, now);
            invitationRows.saveAndFlush(invitation);
            deliveryOutbox.appendClosed(invitation,
                com.sanigest.contract.company.event.CompanyInvitationClosedEvent.Reason.REVOKED, now);
        });

        // Forced reverse order: the delivery is held back and the closing is published first.
        String delivery = "WHERE aggregate_id = ? AND event_type = 'company.invitation.created'";
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() + interval '1 hour' " + delivery,
            invitationId.toString());
        publisher.publishAvailableEvents();
        await("closure recorded in Notification Service", () -> "1".equals(notificationQuery(
            "SELECT count(*) FROM invitation_closures WHERE invitation_id = '" + invitationId + "'")));

        // One minute back: PostgreSQL's clock can be slightly ahead of this JVM's, and the publisher runs only once here.
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() - interval '1 minute' " + delivery,
            invitationId.toString());
        publisher.publishAvailableEvents();
        String byInvitation = " FROM notifications WHERE reference_id = '" + invitationId + "'";
        await("delivery recorded", () -> notificationQuery("SELECT status" + byInvitation) != null);

        assertEquals("CANCELLED", notificationQuery("SELECT status" + byInvitation));
        assertEquals("INVITATION_CLOSED", notificationQuery("SELECT last_error_code" + byInvitation));
        assertEquals("0", notificationQuery("SELECT count(*) FROM notification_payloads p JOIN notifications n "
            + "ON n.id = p.notification_id WHERE n.reference_id = '" + invitationId + "'"), "no stored token");
        Thread.sleep(3_000); // several worker cycles (poll 500 ms)
        assertTrue(messagesTo(recipient).isEmpty(), "no email for a closed invitation");
    }

    /** Sum of offsets committed by Notification Service's group (the topic only receives the 2 records). */
    private static long committedOffsets() throws Exception {
        try (var admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            return admin.listConsumerGroupOffsets(NOTIFICATION_GROUP).partitionsToOffsetAndMetadata().get(30, TimeUnit.SECONDS)
                .values().stream().filter(java.util.Objects::nonNull).mapToLong(o -> o.offset()).sum();
        }
    }

    private List<JsonNode> awaitMessages(int expected) throws Exception {
        await(expected + " email(s) in Mailpit", () -> messagesTo(RECIPIENT).size() >= expected);
        return messagesTo(RECIPIENT);
    }

    private List<JsonNode> messagesTo(String address) throws Exception {
        var found = new ArrayList<JsonNode>();
        for (JsonNode m : mailpit("/api/v1/messages?limit=500").get("messages")) {
            for (JsonNode to : m.get("To")) {
                if (address.equals(to.get("Address").asText())) found.add(m);
            }
        }
        return found;
    }

    private JsonNode mailpit(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
            "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path)).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), path);
        return JSON.readTree(response.body());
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
            if (System.nanoTime() > deadline) fail("not reached: " + what);
            Thread.sleep(200);
        }
    }
}
