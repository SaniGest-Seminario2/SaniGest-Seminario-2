package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.RecordHandler;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.enums.status.InboxStatus;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.InboxEventRepository;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.RejectedMessageService;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.MeterRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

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
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real consumption (§39, TC-01…TC-07): Kafka and PostgreSQL in Testcontainers. Each test uses its own topic
 * and consumer group. The consumers are built with the same beans and the same client configuration as
 * {@code KafkaConsumerConfiguration} (the context bean is disabled so that instances can be stopped,
 * restarted and duplicated). The offsets are verified in the broker with {@link Admin}.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    // With the database paused (TC-03) the operations must fail in seconds, not hang.
    "spring.datasource.hikari.connection-timeout=2000",
    "spring.datasource.hikari.validation-timeout=1000",
    "spring.datasource.hikari.data-source-properties.socketTimeout=3",
    "spring.datasource.hikari.data-source-properties.connectTimeout=2"
})
class InboxKafkaIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    static final ConsumerOptions OPTIONS = new ConsumerOptions(Duration.ofMillis(200), Duration.ofMillis(200),
        Duration.ofSeconds(1), 3, Duration.ofSeconds(10));

    static Admin admin;
    static KafkaProducer<String, String> producer;

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired RejectedMessageService quarantine;
    @Autowired InboxMetrics metrics;
    @Autowired MeterRegistry registry;
    @Autowired InboxEventRepository inboxEvents;
    @Autowired NotificationKafkaProperties kafkaProperties;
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
        group = "sanigest-notification-service-test-" + suffix;
        admin.createTopics(List.of(new NewTopic(topic, 2, (short) 1))).all().get(30, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (var release : resources.reversed()) release.close();
    }

    // ---------- helpers ----------

    /** MessagingService like the production one: forConsumers + client properties from NotificationKafkaProperties. */
    private MessagingService messaging() {
        var messaging = KafkaMessagingService.forConsumers(KAFKA.getBootstrapServers(), group,
            kafkaProperties.clientProperties());
        resources.add(messaging);
        return messaging;
    }

    private CompanyInvitationKafkaConsumer consumer(MessagingService messaging) {
        var consumer = new CompanyInvitationKafkaConsumer(messaging, validator, inbox, quarantine, metrics, topic,
            OPTIONS, clock);
        resources.add(consumer::stop);
        return consumer;
    }

    private CompanyInvitationKafkaConsumer startConsumer() {
        var consumer = consumer(messaging());
        consumer.start();
        return consumer;
    }

    private void send(int partition, InvitationEventFixtures.Fixture fixture) throws Exception {
        send(partition, fixture.invitationId().toString(), fixture.json(), fixture.eventId().toString());
    }

    private void send(int partition, String key, String value, String eventId) throws Exception {
        var headers = new RecordHeaders();
        if (eventId != null) headers.add(MessagingService.EVENT_ID_HEADER, eventId.getBytes(StandardCharsets.UTF_8));
        producer.send(new ProducerRecord<>(topic, partition, key, value, headers)).get(10, TimeUnit.SECONDS);
    }

    private InvitationEventFixtures.Fixture fresh() {
        return InvitationEventFixtures.valid(clock.instant().minusSeconds(60));
    }

    private long committed(int partition) throws Exception {
        Map<TopicPartition, OffsetAndMetadata> offsets = admin.listConsumerGroupOffsets(group)
            .partitionsToOffsetAndMetadata().get(10, TimeUnit.SECONDS);
        var offset = offsets.get(new TopicPartition(topic, partition));
        return offset == null ? -1 : offset.offset();
    }

    private long committedTotal() throws Exception {
        return Math.max(0, committed(0)) + Math.max(0, committed(1));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private InboxStatus inboxStatus(UUID eventId) {
        return inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, eventId)
            .map(inboxEvent -> inboxEvent.getStatus()).orElse(null);
    }

    private double counter(String name) {
        return registry.find(name).counters().stream().mapToDouble(counter -> counter.count()).sum();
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

    private static void during(Duration duration, String what, BooleanSupplier invariant) throws Exception {
        long end = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < end) {
            assertTrue(invariant.getAsBoolean(), what);
            Thread.sleep(100);
        }
    }

    // ---------- TC-01 ----------

    @Test
    void tc01RealConsumptionPersistsAndCommitsOffset() throws Exception {
        startConsumer();
        var fixture = fresh();
        send(0, fixture);

        await("offset committed", () -> committed(0) == 1);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(fixture.eventId()),
            "the offset is committed after the PostgreSQL commit");
        assertEquals(1, count("notifications"));
        assertEquals(1, count("notification_payloads"));
        assertEquals(fixture.eventId(), jdbc.queryForObject("SELECT source_event_id FROM notifications", UUID.class));
        assertEquals(fixture.event().protectedToken().ciphertext(), jdbc.queryForObject(
            "SELECT protected_data->'token'->>'ciphertext' FROM notification_payloads", String.class));
        var row = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME,
            fixture.eventId()).orElseThrow();
        assertEquals(topic, row.getTopic());
        assertEquals(0, row.getPartitionNumber());
        assertEquals(0L, row.getKafkaOffset());
    }

    // ---------- TC-02 ----------

    @Test
    void tc02SameEventPublishedTwiceCreatesOneNotification() throws Exception {
        startConsumer();
        var fixture = fresh();
        send(0, fixture);
        send(1, fixture); // another partition: it arrives as another Kafka record with the same eventId
        send(0, fixture);

        await("three offsets committed", () -> committed(0) == 2 && committed(1) == 1);
        assertEquals(1, count("inbox_events"));
        assertEquals(1, count("notifications"));
        assertEquals(1, count("notification_payloads"));
        assertEquals(0, count("rejected_kafka_messages"));
    }

    // ---------- TC-03 ----------

    @Test
    void tc03DatabaseUnavailableKeepsOffsetAndRecoversWhenItReturns() throws Exception {
        startConsumer();
        var docker = DockerClientFactory.instance().client();
        double failuresBefore = counter("sanigest.inbox.processing.failure");
        var fixture = fresh();
        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            send(0, fixture);
            await("transient failure recorded", () -> counter("sanigest.inbox.processing.failure") > failuresBefore);
            during(Duration.ofSeconds(4), "sin offset confirmado mientras PostgreSQL no responde", () -> {
                try {
                    return committed(0) == -1;
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        await("processed after the recovery", () -> committed(0) == 1);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(fixture.eventId()));
        assertEquals(1, count("notifications"));
        assertEquals(0, count("rejected_kafka_messages"), "a transient failure does not go to quarantine");
        assertTrue(counter("sanigest.inbox.processing.failure") - failuresBefore >= 1);
    }

    // ---------- TC-04 ----------

    @Test
    void tc04CrashAfterDatabaseCommitBeforeOffsetCommitIsDeduplicatedOnRedelivery() throws Exception {
        // Instance A: it processes and commits in PostgreSQL, but "crashes" before committing the offset.
        var consumer = consumer(messaging());
        var crashed = new AtomicInteger();
        RecordHandler crashAfterCommit = record -> {
            consumer.onRecord(record);
            crashed.incrementAndGet();
            throw new IllegalStateException("simulated crash before the offset commit");
        };
        var firstMessaging = messaging();
        var subA = firstMessaging.subscribeRecords(topic, OPTIONS, crashAfterCommit);
        var fixture = fresh();
        send(0, fixture);

        await("A committed the transaction", () -> crashed.get() >= 1);
        subA.close();
        firstMessaging.close();
        assertEquals(InboxStatus.PROCESSED, inboxStatus(fixture.eventId()));
        assertEquals(-1, committed(0), "the offset was not committed");
        double duplicatesBefore = counter("sanigest.inbox.events.duplicate");

        // Instance B of the same group: it receives the record again.
        startConsumer();
        await("B commits the offset", () -> committed(0) == 1);
        assertEquals(1, count("notifications"), "Inbox prevents the second notification");
        assertEquals(1, count("notification_payloads"));
        assertTrue(counter("sanigest.inbox.events.duplicate") > duplicatesBefore, "the redelivery was DUPLICATE");
    }

    // ---------- TC-05 ----------

    @Test
    void tc05InvalidMessageIsQuarantinedAndDoesNotBlockThePartition() throws Exception {
        startConsumer();
        var fixture = fresh();
        send(0, "k", "{no es json", null);
        String owner = InvitationEventFixtures.mutate(fresh().json(),
            node -> InvitationEventFixtures.data(node).put("role", "OWNER"));
        send(0, "k", owner, null);
        send(0, fixture);

        await("the three offsets committed", () -> committed(0) == 3);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(fixture.eventId()), "the later valid message is processed");
        assertEquals(List.of("MALFORMED_JSON", "ROLE_NOT_INVITABLE"), jdbc.queryForList(
            "SELECT error_code FROM rejected_kafka_messages ORDER BY kafka_offset", String.class));
        assertEquals(1, count("notifications"), "the invalid ones create no notification");
        assertEquals(0, jdbc.queryForObject("""
            SELECT count(*) FROM rejected_kafka_messages t WHERE t::text LIKE '%no es json%' OR t::text LIKE '%OWNER%'
            """, Integer.class), "the quarantine does not store the payload");
    }

    // ---------- TC-06 ----------

    @Test
    void tc06RestartDuringProcessingRecoversWithoutDuplicates() throws Exception {
        var processed = new AtomicInteger();
        var firstMessaging = messaging();
        var first = consumer(firstMessaging);
        var sub1 = firstMessaging.subscribeRecords(topic, OPTIONS, record -> {
            first.onRecord(record);
            processed.incrementAndGet();
            Thread.sleep(150); // slow processing: the restart happens in the middle of the batch
        });
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            var fixture = fresh();
            ids.add(fixture.eventId());
            send(i % 2, fixture);
        }
        await("processing in progress", () -> processed.get() >= 2);
        sub1.close(); // orderly stop: the record in progress finishes; what is pending stays uncommitted
        firstMessaging.close();
        assertTrue(processed.get() < 8, "the restart happened during processing");

        startConsumer();
        await("everything committed after the restart", () -> committedTotal() == 8);
        assertEquals(8, count("notifications"));
        assertEquals(8, count("inbox_events"));
        for (UUID id : ids) assertEquals(InboxStatus.PROCESSED, inboxStatus(id));
    }

    // ---------- TC-07 ----------

    @Test
    void tc07TwoInstancesInTheSameGroupShareWorkAndNeverDuplicate() throws Exception {
        List<String> byInstance = new CopyOnWriteArrayList<>();
        for (String name : List.of("A", "B")) {
            var messaging = messaging();
            var consumer = consumer(messaging);
            var subscription = messaging.subscribeRecords(topic, OPTIONS, record -> {
                consumer.onRecord(record);
                byInstance.add(name);
            });
            resources.add(subscription);
        }
        await("two members with one partition each", () -> {
            var description = admin.describeConsumerGroups(List.of(group)).describedGroups().get(group).get(10, TimeUnit.SECONDS);
            return description.members().size() == 2
                && description.members().stream().allMatch(member -> member.assignment().topicPartitions().size() == 1);
        });

        // Each event is published to both partitions: different instances receive it at the same time.
        for (int i = 0; i < 10; i++) {
            var fixture = fresh();
            send(0, fixture);
            send(1, fixture);
        }
        await("20 offsets committed", () -> committed(0) == 10 && committed(1) == 10);
        assertEquals(10, count("notifications"), "one notification per eventId");
        assertEquals(10, count("inbox_events"));
        assertEquals(10, count("notification_payloads"));
        assertTrue(byInstance.contains("A") && byInstance.contains("B"), "distributed processing: " + byInstance);
    }
}
