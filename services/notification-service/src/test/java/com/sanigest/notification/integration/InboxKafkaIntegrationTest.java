package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.RecordHandler;
import com.sanigest.notification.config.NotificationKafkaProperties;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.repository.InboxEventRepository;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.enums.InboxStatus;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.service.RejectedMessageService;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.MeterRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 * Consumo real (§39, TC-01…TC-07): Kafka y PostgreSQL en Testcontainers. Cada prueba usa su propio topic y
 * consumer group. Los consumidores se construyen con los mismos beans y la misma configuración de cliente que
 * {@code KafkaConsumerConfiguration} (el bean de contexto está deshabilitado para poder detener, reiniciar y
 * duplicar instancias). Los offsets se verifican en el broker con {@link Admin}.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    // Con la base pausada (TC-03) las operaciones deben fallar en segundos, no quedarse colgadas.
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
        var p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.ACKS_CONFIG, "all");
        producer = new KafkaProducer<>(p);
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
        for (var r : resources.reversed()) r.close();
    }

    // ---------- apoyo ----------

    /** MessagingService como el de producción: forConsumers + propiedades de cliente de NotificationKafkaProperties. */
    private MessagingService messaging() {
        var m = KafkaMessagingService.forConsumers(KAFKA.getBootstrapServers(), group, kafkaProperties.clientProperties());
        resources.add(m);
        return m;
    }

    private CompanyInvitationKafkaConsumer consumer(MessagingService m) {
        var c = new CompanyInvitationKafkaConsumer(m, validator, inbox, quarantine, metrics, topic, OPTIONS, clock);
        resources.add(c::stop);
        return c;
    }

    private CompanyInvitationKafkaConsumer startConsumer() {
        var c = consumer(messaging());
        c.start();
        return c;
    }

    private void send(int partition, InvitationEventFixtures.Fixture f) throws Exception {
        send(partition, f.invitationId().toString(), f.json(), f.eventId().toString());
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
        var o = offsets.get(new TopicPartition(topic, partition));
        return o == null ? -1 : o.offset();
    }

    private long committedTotal() throws Exception {
        return Math.max(0, committed(0)) + Math.max(0, committed(1));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private InboxStatus inboxStatus(UUID eventId) {
        return inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, eventId)
            .map(e -> e.getStatus()).orElse(null);
    }

    private double counter(String name) {
        return registry.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
    }

    interface Check {
        boolean ok() throws Exception;
    }

    private static void await(String what, Check check) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!check.ok()) {
            if (System.nanoTime() > deadline) fail("no se alcanzó: " + what);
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
        var f = fresh();
        send(0, f);

        await("offset confirmado", () -> committed(0) == 1);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(f.eventId()), "el offset se confirma tras el commit en PostgreSQL");
        assertEquals(1, count("notifications"));
        assertEquals(1, count("notification_payloads"));
        assertEquals(f.eventId(), jdbc.queryForObject("SELECT source_event_id FROM notifications", UUID.class));
        assertEquals(f.event().protectedToken().ciphertext(), jdbc.queryForObject(
            "SELECT protected_data->'token'->>'ciphertext' FROM notification_payloads", String.class));
        var row = inboxEvents.findByConsumerNameAndEventId(CompanyInvitationKafkaConsumer.CONSUMER_NAME, f.eventId()).orElseThrow();
        assertEquals(topic, row.getTopic());
        assertEquals(0, row.getPartitionNumber());
        assertEquals(0L, row.getKafkaOffset());
    }

    // ---------- TC-02 ----------

    @Test
    void tc02SameEventPublishedTwiceCreatesOneNotification() throws Exception {
        startConsumer();
        var f = fresh();
        send(0, f);
        send(1, f); // otra partición: llega como otro registro Kafka con el mismo eventId
        send(0, f);

        await("tres offsets confirmados", () -> committed(0) == 2 && committed(1) == 1);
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
        var f = fresh();
        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            send(0, f);
            await("fallo transitorio registrado", () -> counter("sanigest.inbox.processing.failure") > failuresBefore);
            during(Duration.ofSeconds(4), "sin offset confirmado mientras PostgreSQL no responde", () -> {
                try {
                    return committed(0) == -1;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        await("procesado tras la recuperación", () -> committed(0) == 1);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(f.eventId()));
        assertEquals(1, count("notifications"));
        assertEquals(0, count("rejected_kafka_messages"), "un fallo transitorio no va a cuarentena");
        assertTrue(counter("sanigest.inbox.processing.failure") - failuresBefore >= 1);
    }

    // ---------- TC-04 ----------

    @Test
    void tc04CrashAfterDatabaseCommitBeforeOffsetCommitIsDeduplicatedOnRedelivery() throws Exception {
        // Instancia A: procesa y confirma en PostgreSQL, pero "cae" antes de confirmar el offset.
        var a = consumer(messaging());
        var crashed = new AtomicInteger();
        RecordHandler crashAfterCommit = record -> {
            a.onRecord(record);
            crashed.incrementAndGet();
            throw new IllegalStateException("caída simulada antes del commit del offset");
        };
        var mA = messaging();
        var subA = mA.subscribeRecords(topic, OPTIONS, crashAfterCommit);
        var f = fresh();
        send(0, f);

        await("A confirmó la transacción", () -> crashed.get() >= 1);
        subA.close();
        mA.close();
        assertEquals(InboxStatus.PROCESSED, inboxStatus(f.eventId()));
        assertEquals(-1, committed(0), "el offset no se confirmó");
        double duplicatesBefore = counter("sanigest.inbox.events.duplicate");

        // Instancia B del mismo grupo: recibe de nuevo el registro.
        startConsumer();
        await("B confirma el offset", () -> committed(0) == 1);
        assertEquals(1, count("notifications"), "Inbox evita la segunda notificación");
        assertEquals(1, count("notification_payloads"));
        assertTrue(counter("sanigest.inbox.events.duplicate") > duplicatesBefore, "la reentrega fue DUPLICATE");
    }

    // ---------- TC-05 ----------

    @Test
    void tc05InvalidMessageIsQuarantinedAndDoesNotBlockThePartition() throws Exception {
        startConsumer();
        var f = fresh();
        send(0, "k", "{no es json", null);
        String owner = InvitationEventFixtures.mutate(fresh().json(), r -> InvitationEventFixtures.data(r).put("role", "OWNER"));
        send(0, "k", owner, null);
        send(0, f);

        await("los tres offsets confirmados", () -> committed(0) == 3);
        assertEquals(InboxStatus.PROCESSED, inboxStatus(f.eventId()), "el mensaje válido posterior se procesa");
        assertEquals(List.of("MALFORMED_JSON", "ROLE_NOT_INVITABLE"), jdbc.queryForList(
            "SELECT error_code FROM rejected_kafka_messages ORDER BY kafka_offset", String.class));
        assertEquals(1, count("notifications"), "los inválidos no crean notificación");
        assertEquals(0, jdbc.queryForObject("""
            SELECT count(*) FROM rejected_kafka_messages t WHERE t::text LIKE '%no es json%' OR t::text LIKE '%OWNER%'
            """, Integer.class), "la cuarentena no guarda el payload");
    }

    // ---------- TC-06 ----------

    @Test
    void tc06RestartDuringProcessingRecoversWithoutDuplicates() throws Exception {
        var processed = new AtomicInteger();
        var m1 = messaging();
        var first = consumer(m1);
        var sub1 = m1.subscribeRecords(topic, OPTIONS, record -> {
            first.onRecord(record);
            processed.incrementAndGet();
            Thread.sleep(150); // procesamiento lento: el reinicio ocurre a mitad del lote
        });
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            var f = fresh();
            ids.add(f.eventId());
            send(i % 2, f);
        }
        await("procesamiento en curso", () -> processed.get() >= 2);
        sub1.close(); // parada ordenada: el registro en curso termina; lo pendiente queda sin confirmar
        m1.close();
        assertTrue(processed.get() < 8, "el reinicio ocurrió durante el procesamiento");

        startConsumer();
        await("todo confirmado tras el reinicio", () -> committedTotal() == 8);
        assertEquals(8, count("notifications"));
        assertEquals(8, count("inbox_events"));
        for (UUID id : ids) assertEquals(InboxStatus.PROCESSED, inboxStatus(id));
    }

    // ---------- TC-07 ----------

    @Test
    void tc07TwoInstancesInTheSameGroupShareWorkAndNeverDuplicate() throws Exception {
        List<String> byInstance = new CopyOnWriteArrayList<>();
        for (String name : List.of("A", "B")) {
            var m = messaging();
            var c = consumer(m);
            var sub = m.subscribeRecords(topic, OPTIONS, record -> {
                c.onRecord(record);
                byInstance.add(name);
            });
            resources.add(sub);
        }
        await("dos miembros con una partición cada uno", () -> {
            var description = admin.describeConsumerGroups(List.of(group)).describedGroups().get(group).get(10, TimeUnit.SECONDS);
            return description.members().size() == 2
                && description.members().stream().allMatch(mm -> mm.assignment().topicPartitions().size() == 1);
        });

        // Cada evento se publica en las dos particiones: lo reciben instancias distintas a la vez.
        for (int i = 0; i < 10; i++) {
            var f = fresh();
            send(0, f);
            send(1, f);
        }
        await("20 offsets confirmados", () -> committed(0) == 10 && committed(1) == 10);
        assertEquals(10, count("notifications"), "una notificación por eventId");
        assertEquals(10, count("inbox_events"));
        assertEquals(10, count("notification_payloads"));
        assertTrue(byInstance.contains("A") && byInstance.contains("B"), "procesamiento distribuido: " + byInstance);
    }
}
