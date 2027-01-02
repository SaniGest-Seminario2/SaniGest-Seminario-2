package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.security.InvitationTokenDecryptionService;
import com.sanigest.notification.security.NotificationSecretResolver;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.RejectedMessageService;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.InvitationEventFixtures.Fixture;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * §34 TC-03 and §35 TC-01…TC-05 with real Kafka and PostgreSQL 17 (Testcontainers), decryption enabled with the TEST
 * ONLY key of {@link InvitationEventFixtures}. The events are published exactly as Company Service serializes them
 * (see {@link InvitationCryptoInteroperabilityTest}); the full flow with Company Service running is in its
 * {@code CompanyToNotificationE2ETest}. The consumer decrypts <b>nothing</b>: it only persists; decryption happens
 * afterwards, with {@link NotificationSecretResolver}. {@link JavaMailSender} is a mock to verify that nothing is
 * sent.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    "notification.invitation.decryption.enabled=true",
    "notification.invitation.decryption.key-id=" + InvitationEventFixtures.TEST_KEY_ID,
    "notification.invitation.decryption.key=" + InvitationEventFixtures.TEST_KEY_BASE64,
    "notification.invitation.decryption.previous-keys="
})
class InvitationDecryptionKafkaIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    static final ConsumerOptions OPTIONS = new ConsumerOptions(Duration.ofMillis(200), Duration.ofMillis(200),
        Duration.ofSeconds(1), 3, Duration.ofSeconds(10));
    static final JsonMapper JSON = JsonMapper.builder().build();

    static Admin admin;
    static KafkaProducer<String, String> producer;

    @MockitoBean JavaMailSender mailSender;

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired RejectedMessageService quarantine;
    @Autowired InboxMetrics metrics;
    @Autowired NotificationKafkaProperties kafkaProperties;
    @Autowired NotificationSecretResolver resolver;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationPayloadRepository payloads;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired InvitationDecryptionProperties decryptionProperties;
    @Autowired HealthIndicator invitationDecryptionHealthIndicator;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;

    private final List<AutoCloseable> resources = new ArrayList<>();
    private String topic;
    private String group;

    @BeforeAll
    static void clients() {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
        var properties = new Properties();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        properties.put(ProducerConfig.ACKS_CONFIG, "all");
        producer = new KafkaProducer<>(properties);
    }

    @AfterAll
    static void closeClients() {
        producer.close();
        admin.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        topic = "company.invitation.delivery.v1." + suffix;
        group = "sanigest-notification-decryption-test-" + suffix;
        admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
        var messaging = KafkaMessagingService.forConsumers(KAFKA.getBootstrapServers(), group,
            kafkaProperties.clientProperties());
        resources.add(messaging);
        var consumer = new CompanyInvitationKafkaConsumer(messaging, validator, inbox, quarantine, metrics, topic,
            OPTIONS, clock);
        resources.add(consumer::stop);
        consumer.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (var release : resources.reversed()) release.close();
    }

    @Test
    void decryptionComponentIsReady() {
        assertEquals(Status.UP, invitationDecryptionHealthIndicator.health(false).getStatus());
    }

    // ---------- §35 TC-01 + §34 TC-03 ----------

    @Test
    void tc01FullFlowRecoversTheTokenWhoseHashCompanyServiceStored() throws Exception {
        Fixture fixture = fresh();
        // What Company Service stores in company_invitations.token_hash (here, within the test).
        String companyStoredHash = InvitationEventFixtures.sha256Hex(fixture.rawToken());

        send(fixture.json(), fixture.eventId());
        await("offset committed", () -> committed() == 1);

        UUID notificationId = notificationId(fixture.eventId());
        // TC-03: the material read from PostgreSQL (jsonb) is exactly what was published.
        JsonNode stored = JSON.readTree(jdbc.queryForObject(
            "SELECT protected_data::text FROM notification_payloads WHERE notification_id = ?", String.class, notificationId));
        var encryptedInvitationToken = fixture.event().protectedToken();
        assertEquals(encryptedInvitationToken.algorithm(), stored.get("token").get("algorithm").stringValue());
        assertEquals(encryptedInvitationToken.keyId(), stored.get("token").get("keyId").stringValue());
        assertEquals(encryptedInvitationToken.nonce(), stored.get("token").get("nonce").stringValue());
        assertEquals(encryptedInvitationToken.ciphertext(), stored.get("token").get("ciphertext").stringValue());
        assertEquals(fixture.event().data().expiresAt().toString(), stored.get("aad").get("expiresAt").stringValue());

        try (DecryptedInvitationToken token = resolver.resolveInvitationToken(notificationId, null)) {
            assertEquals(companyStoredHash, InvitationEventFixtures.sha256Hex(read(token)));
        }
        assertTokenNeverPersisted(fixture.rawToken());
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM notifications WHERE id = ?", String.class, notificationId),
            "decryption does not change statuses");
        verifyNoInteractions(mailSender);
    }

    // ---------- §35 TC-02 ----------

    @Test
    void tc02DuplicateEventKeepsTheOriginalPayloadAndMaterial() throws Exception {
        Fixture fixture = fresh();
        send(fixture.json(), fixture.eventId());
        await("first offset", () -> committed() == 1);
        UUID notificationId = notificationId(fixture.eventId());
        var before = jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads");

        send(fixture.json(), fixture.eventId());
        await("second offset", () -> committed() == 2);

        assertEquals(1, count("notifications"));
        assertEquals(1, count("notification_payloads"));
        assertEquals(before, jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads"),
            "the payload is not replaced");
        try (var token = resolver.resolveInvitationToken(notificationId, null)) {
            assertEquals(fixture.rawToken(), read(token));
        }
        verifyNoInteractions(mailSender);
    }

    // ---------- §35 TC-03 ----------

    @Test
    void tc03TamperedButStructurallyValidCiphertextIsAcceptedByTheInboxAndRejectedByDecryption() throws Exception {
        Fixture fixture = fresh();
        String tampered = InvitationEventFixtures.mutate(fixture.json(), root -> {
            var token = InvitationEventFixtures.token(root);
            byte[] ciphertext = Base64.getDecoder().decode(token.get("ciphertext").stringValue());
            ciphertext[0] ^= 1;
            token.put("ciphertext", Base64.getEncoder().encodeToString(ciphertext));
        });
        send(tampered, fixture.eventId());
        await("offset committed", () -> committed() == 1);
        // The consumer's structural validation accepts it: it does not prove authenticity.
        assertEquals("PROCESSED", jdbc.queryForObject("SELECT status FROM inbox_events WHERE event_id = ?",
            String.class, fixture.eventId()));

        var exception = assertThrows(InvitationDecryptionException.class,
            () -> resolver.resolveInvitationToken(notificationId(fixture.eventId()), null));
        assertEquals(DecryptionFailure.INVALID_AUTHENTICATION_TAG, exception.failure());
        assertFalse(exception.retryable());
    }

    // ---------- §35 TC-04 ----------

    @Test
    void tc04ExpiredInvitationsAreNeverDecryptedForDelivery() throws Exception {
        // a) Already expired on arrival: EXPIRED, without a payload.
        Instant now = clock.instant();
        Fixture late = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, "ana@example.com", "CASHIER",
            now.minus(Duration.ofHours(3)), now.minus(Duration.ofHours(1)), InvitationEventFixtures.TEST_KEY_ID,
            InvitationEventFixtures.TEST_KEY);
        send(late.json(), late.eventId());
        await("offset committed", () -> committed() == 1);
        UUID expiredId = notificationId(late.eventId());
        assertEquals(0, count("notification_payloads"));
        assertEquals(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, assertThrows(InvitationDecryptionException.class,
            () -> resolver.resolveInvitationToken(expiredId, null)).failure());

        // b) Valid on arrival, expired when decryption is attempted.
        Fixture fixture = fresh();
        send(fixture.json(), fixture.eventId());
        await("second offset", () -> committed() == 2);
        var later = new NotificationSecretResolver(notifications, payloads, transactionManager,
            new InvitationTokenDecryptionService(ConfiguredDecryptionKeyProvider.from(decryptionProperties),
                new InvitationDecryptionMetrics(new SimpleMeterRegistry())),
            Clock.fixed(fixture.event().data().expiresAt(), ZoneOffset.UTC));
        assertEquals(DecryptionFailure.INVITATION_EXPIRED, assertThrows(InvitationDecryptionException.class,
            () -> later.resolveInvitationToken(notificationId(fixture.eventId()), null)).failure());
        verifyNoInteractions(mailSender);
    }

    // ---------- §35 TC-05 ----------

    @Test
    void tc05AfterARestartWithTheSameKeysTheSecretIsStillRecoverable() throws Exception {
        Fixture fixture = fresh();
        send(fixture.json(), fixture.eventId());
        await("offset committed", () -> committed() == 1);
        UUID notificationId = notificationId(fixture.eventId());

        // Simulated restart of the component: new provider and resolver built from the same configuration (same
        // keys; nothing is generated on startup) on the same database.
        var restartedKeys = ConfiguredDecryptionKeyProvider.from(decryptionProperties);
        assertEquals(List.of(InvitationEventFixtures.TEST_KEY_ID), List.copyOf(restartedKeys.authorizedKeyIds()));
        var restarted = new NotificationSecretResolver(notifications, payloads, transactionManager,
            new InvitationTokenDecryptionService(restartedKeys, new InvitationDecryptionMetrics(new SimpleMeterRegistry())), clock);
        try (var token = restarted.resolveInvitationToken(notificationId, null)) {
            assertEquals(fixture.rawToken(), read(token));
        }
    }

    // ---------- helpers ----------

    private Fixture fresh() {
        return InvitationEventFixtures.valid(clock.instant().minusSeconds(60));
    }

    private void send(String json, UUID eventId) throws Exception {
        var headers = new RecordHeaders();
        headers.add(MessagingService.EVENT_ID_HEADER, eventId.toString().getBytes(StandardCharsets.UTF_8));
        producer.send(new ProducerRecord<>(topic, 0, eventId.toString(), json, headers)).get(10, TimeUnit.SECONDS);
    }

    private long committed() throws Exception {
        Map<TopicPartition, OffsetAndMetadata> offsets = admin.listConsumerGroupOffsets(group)
            .partitionsToOffsetAndMetadata().get(10, TimeUnit.SECONDS);
        var offset = offsets.get(new TopicPartition(topic, 0));
        return offset == null ? -1 : offset.offset();
    }

    private UUID notificationId(UUID eventId) {
        return jdbc.queryForObject("SELECT id FROM notifications WHERE source_event_id = ?", UUID.class, eventId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private void assertTokenNeverPersisted(String rawToken) {
        assertEquals(0, jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM inbox_events t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM notifications t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM notification_payloads t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM rejected_kafka_messages t WHERE t::text LIKE ?)
            """, Integer.class, "%" + rawToken + "%", "%" + rawToken + "%", "%" + rawToken + "%", "%" + rawToken + "%"));
    }

    private static String read(DecryptedInvitationToken token) {
        return token.withToken(characters -> new StringBuilder().append(characters).toString());
    }

    interface Check {
        boolean ok() throws Exception;
    }

    private static void await(String what, Check check) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!check.ok()) {
            if (System.nanoTime() > deadline) fail("not reached: " + what);
            Thread.sleep(50);
        }
    }
}
