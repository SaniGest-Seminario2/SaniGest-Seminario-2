package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.NotificationSecretResolver;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.NotificationDeliveryDataLoader;
import com.sanigest.notification.service.RejectedMessageService;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.InvitationEventFixtures.Fixture;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.templates.renderer.CompanyInvitationEmailRenderer;
import com.sanigest.notification.utils.builder.InvitationLinkBuilder;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * §35 TC-01 to TC-05 with real PostgreSQL 17 and Kafka (Testcontainers) and the full Spring context (real beans:
 * loader, renderer registry, resolver, link and template engine). The events are published exactly as Company Service
 * serializes them, encrypted with the TEST ONLY key of {@link InvitationEventFixtures}. The flow with Company Service
 * running (full TC-02) is covered up to persistence by its {@code CompanyToNotificationE2ETest}; rendering has no
 * endpoint (on purpose), so here we start from the same JSON the {@code OutboxPublisher} publishes.
 * {@link JavaMailSender} is a mock to verify that nothing is sent.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    "notification.invitation.decryption.enabled=true",
    "notification.invitation.decryption.key-id=" + InvitationEventFixtures.TEST_KEY_ID,
    "notification.invitation.decryption.key=" + InvitationEventFixtures.TEST_KEY_BASE64,
    "notification.invitation.decryption.previous-keys=",
    "notification.frontend.base-url=https://app.sanigest.example",
    "notification.frontend.invitation-accept-path=/invitations/accept"
})
class CompanyInvitationRenderingIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    static final ConsumerOptions OPTIONS = new ConsumerOptions(Duration.ofMillis(200), Duration.ofMillis(200),
        Duration.ofSeconds(1), 3, Duration.ofSeconds(10));

    static Admin admin;
    static KafkaProducer<String, String> producer;

    @MockitoBean JavaMailSender mailSender;
    @MockitoSpyBean NotificationSecretResolver resolver;

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired RejectedMessageService quarantine;
    @Autowired InboxMetrics metrics;
    @Autowired NotificationKafkaProperties kafkaProperties;
    @Autowired NotificationDeliveryDataLoader loader;
    @Autowired NotificationRendererRegistry renderers;
    @Autowired InvitationLinkBuilder links;
    @Autowired NotificationTemplateEngine templates;
    @Autowired NotificationTemplateCatalog catalog;
    @Autowired NotificationTemplateProperties templateProperties;
    @Autowired FrontendProperties frontend;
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
        group = "sanigest-notification-rendering-test-" + suffix;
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
        resources.clear();
    }

    // ---------- TC-01 + TC-02 ----------

    @Test
    void tc01Tc02RendersFromNotificationDbWithTheOriginalTokenAndChangesNothing() throws Exception {
        Fixture fixture = fresh("ACCOUNTANT");
        send(fixture.json(), fixture.eventId());
        await("offset committed", () -> committed() == 1);
        UUID notificationId = notificationId(fixture.eventId());
        var before = jdbc.queryForMap("SELECT status, attempts, version, updated_at, sent_at FROM notifications WHERE id = ?",
            notificationId);
        var payloadBefore = jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads");

        RenderedEmail email = renderers.render(loader.load(notificationId), null);

        String link = "https://app.sanigest.example/invitations/accept#invitationId=" + fixture.invitationId()
            + "&token=" + fixture.rawToken();
        assertEquals("Has sido invitado a Comercial del Caribe en SaniGest", email.subject());
        assertEquals("ana@example.com", email.recipient());
        assertTrue(email.textBody().contains("\n" + link + "\n"), "original token, configured URL");
        assertTrue(email.htmlBody().contains("href=\"" + link.replace("&", "&amp;") + "\""));
        assertTrue(email.htmlBody().contains("Comercial del Caribe") && email.htmlBody().contains(">Contador</span>"));
        assertEquals(InvitationEventFixtures.sha256Hex(fixture.rawToken()),
            InvitationEventFixtures.sha256Hex(link.substring(link.indexOf("&token=") + 7)), "matches the tokenHash");

        // Without effects: same status, attempts, version; the encrypted material stays the same; nothing in clear text in the
        // database.
        assertEquals(before, jdbc.queryForMap("SELECT status, attempts, version, updated_at, sent_at FROM notifications WHERE id = ?",
            notificationId));
        assertEquals(payloadBefore, jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads"));
        assertNeverPersisted(fixture.rawToken());
        assertNeverPersisted("invitations/accept");
        assertNeverPersisted("Has sido invitado");
        verifyNoInteractions(mailSender);
    }

    // ---------- TC-03 ----------

    @Test
    void tc03DuplicateEventKeepsOneNotificationThatStillRenders() throws Exception {
        Fixture fixture = fresh("CASHIER");
        send(fixture.json(), fixture.eventId());
        await("first offset", () -> committed() == 1);
        var payloadBefore = jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads");
        send(fixture.json(), fixture.eventId());
        await("second offset", () -> committed() == 2);

        assertEquals(1, count("notifications"));
        assertEquals(1, count("notification_payloads"));
        assertEquals(payloadBefore, jdbc.queryForMap("SELECT protected_data::text AS d, version, updated_at FROM notification_payloads"));
        RenderedEmail email = renderers.render(loader.load(notificationId(fixture.eventId())), null);
        assertTrue(email.textBody().contains("&token=" + fixture.rawToken()));
        assertTrue(email.textBody().contains("Rol asignado: Cajero"));
        verifyNoInteractions(mailSender);
    }

    // ---------- TC-04 ----------

    @Test
    void tc04ExpiredNotificationsAreNotDecryptedLinkedOrRendered() throws Exception {
        // a) Expired on arrival: EXPIRED and without a payload.
        Instant now = clock.instant();
        Fixture late = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, "ana@example.com", "CASHIER",
            now.minus(Duration.ofHours(3)), now.minus(Duration.ofHours(1)), InvitationEventFixtures.TEST_KEY_ID,
            InvitationEventFixtures.TEST_KEY);
        send(late.json(), late.eventId());
        await("offset committed", () -> committed() == 1);
        var expired = assertThrows(NotificationRenderingException.class,
            () -> renderers.render(loader.load(notificationId(late.eventId())), null));
        assertEquals(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE, expired.failure());

        // b) Valid on arrival, expired when rendering (the renderer's clock at expiresAt).
        Fixture fixture = fresh("VIEWER");
        send(fixture.json(), fixture.eventId());
        await("second offset", () -> committed() == 2);
        var trackingLinks = org.mockito.Mockito.spy(links);
        var trackingTemplates = org.mockito.Mockito.spy(templates);
        var atExpiry = new CompanyInvitationEmailRenderer(resolver, trackingLinks, trackingTemplates, catalog, templateProperties,
            new RenderingMetrics(new SimpleMeterRegistry()),
            Clock.fixed(fixture.event().data().expiresAt(), ZoneOffset.UTC));
        var exception = assertThrows(NotificationRenderingException.class,
            () -> atExpiry.render(loader.load(notificationId(fixture.eventId())), null));
        assertEquals(RenderingFailure.NOTIFICATION_EXPIRED, exception.failure());

        verifyNoInteractions(resolver, trackingLinks, trackingTemplates, mailSender);
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM notifications WHERE source_event_id = ?",
            String.class, fixture.eventId()), "the renderer does not change the status");
    }

    // ---------- TC-05 ----------

    @Test
    void tc05SpecialCharactersSurviveKafkaPostgresAndRendering() throws Exception {
        String name = "Ñandú & \"Hermanos\" <Distribuciones> 'Caribe' — 東京";
        Fixture fixture = fresh("PURCHASING_MANAGER");
        String json = InvitationEventFixtures.mutate(fixture.json(),
            root -> InvitationEventFixtures.data(root).put("companyName", name));
        send(json, fixture.eventId());
        await("offset committed", () -> committed() == 1);

        RenderedEmail email = renderers.render(loader.load(notificationId(fixture.eventId())), null);
        assertEquals("Has sido invitado a " + name + " en SaniGest", email.subject());
        assertTrue(email.htmlBody().contains("Ñandú &amp; &quot;Hermanos&quot; &lt;Distribuciones&gt; &#39;Caribe&#39; — 東京"));
        assertFalse(email.htmlBody().contains("<Distribuciones>"));
        assertTrue(email.textBody().contains(name));
        assertTrue(email.textBody().contains("Rol asignado: Encargado de compras"));
    }

    @Test
    void springWiringUsesTheValidatedConfiguration() {
        assertEquals("https://app.sanigest.example/invitations/accept", frontend.invitationAcceptUrl());
        assertEquals("es-DO", templateProperties.locale().toLanguageTag());
        assertEquals("America/Santo_Domingo", templateProperties.zone().getId());
        assertThrows(NotificationRenderingException.class, () -> loader.load(UUID.randomUUID()));
    }

    // ---------- helpers ----------

    private Fixture fresh(String role) {
        Instant now = clock.instant();
        return InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, "ana@example.com", role,
            now.minusSeconds(60), now.plus(Duration.ofHours(48)), InvitationEventFixtures.TEST_KEY_ID,
            InvitationEventFixtures.TEST_KEY);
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

    private void assertNeverPersisted(String text) {
        String like = "%" + text + "%";
        assertEquals(0, jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM inbox_events t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM notifications t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM notification_payloads t WHERE t::text LIKE ?)
                 + (SELECT count(*) FROM rejected_kafka_messages t WHERE t::text LIKE ?)
            """, Integer.class, like, like, like, like), text);
    }

    private static void await(String what, ThrowingBooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            TimeUnit.MILLISECONDS.sleep(100);
        }
        fail("Timed out waiting for: " + what);
    }

    @FunctionalInterface
    interface ThrowingBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }
}
