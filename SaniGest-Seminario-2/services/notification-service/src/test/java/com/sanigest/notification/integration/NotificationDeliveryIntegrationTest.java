package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.service.NotificationDeliveryWorker;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.support.InboxDeliveries;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.SmtpOutageProxy;

import io.micrometer.core.instrument.MeterRegistry;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * §37: entrega automática de extremo a extremo dentro de Notification Service, con el contexto Spring completo, el
 * scheduler real, PostgreSQL 17 y Mailpit reales (Testcontainers, efímeros). Las notificaciones llegan por el camino
 * real del Inbox; el token es SINTÉTICO, cifrado con la clave SOLO DE PRUEBA. Solo destinatarios ficticios de
 * example.com. El SMTP es Mailpit a través de {@link SmtpOutageProxy} (127.0.0.1) para simular su caída sin detener el
 * contenedor; ningún correo puede salir a otro destino. Mailpit se inspecciona con su API REST y nunca se vacía.
 */
@Testcontainers
@DirtiesContext // cierra el worker y el scheduler antes de que se detengan los contenedores de esta clase
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    "notification.mail.enabled=true",
    "notification.delivery.enabled=true",
    "notification.delivery.poll-interval=200ms",
    "notification.delivery.initial-backoff=300ms",
    "notification.delivery.max-backoff=1s",
    "notification.delivery.max-attempts=20",
    "notification.delivery.cleanup-enabled=false",
    "notification.invitation.decryption.enabled=true",
    "notification.invitation.decryption.key-id=" + InvitationEventFixtures.TEST_KEY_ID,
    "notification.invitation.decryption.key=" + InvitationEventFixtures.TEST_KEY_BASE64
})
class NotificationDeliveryIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryIntegrationTest.class);
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String IMAGE = "axllent/mailpit:" + Objects.requireNonNullElse(System.getenv("MAILPIT_VERSION"), "latest");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>(DockerImageName.parse(IMAGE))
        .withExposedPorts(1025, 8025)
        .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200));

    static SmtpOutageProxy proxy;

    @DynamicPropertySource
    static void smtp(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", () -> proxy().port());
    }

    static synchronized SmtpOutageProxy proxy() {
        if (proxy == null) {
            try {
                proxy = new SmtpOutageProxy(MAILPIT.getHost(), MAILPIT.getMappedPort(1025));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return proxy;
    }

    @AfterAll
    static void closeProxy() throws Exception {
        if (proxy != null) proxy.close();
    }

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired NotificationDeliveryWorker worker;
    @Autowired JavaMailSenderImpl mailSender;
    @Autowired MailProperties mailProperties;
    @Autowired MeterRegistry registry;

    final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void restoreSmtp() {
        proxy().up();
    }

    // ---------- apoyo ----------

    String recipient(String role) {
        return role + "." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    InvitationEventFixtures.Fixture invitation(String email, Duration ttl) {
        Instant occurred = clock.instant().minusSeconds(60);
        return InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, email, "CASHIER", occurred,
            occurred.plus(ttl), InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY);
    }

    UUID consume(InvitationEventFixtures.Fixture f) {
        assertEquals(InboxProcessingResult.PROCESSED, InboxDeliveries.deliver(validator, inbox, f.json(), clock.instant()));
        return jdbc.queryForObject("SELECT id FROM notifications WHERE source_event_id = ?", UUID.class, f.eventId());
    }

    Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM notifications WHERE id = ?", id);
    }

    String status(UUID id) {
        return (String) row(id).get("status");
    }

    boolean hasProtectedData(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT protected_data IS NOT NULL FROM notification_payloads WHERE notification_id = ?", Boolean.class, id));
    }

    void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("no se alcanzó: " + what);
            TimeUnit.MILLISECONDS.sleep(100);
        }
    }

    List<JsonNode> messagesTo(String address) {
        try {
            var found = new ArrayList<JsonNode>();
            for (JsonNode m : get("/api/v1/messages?limit=500").get("messages")) {
                for (JsonNode to : m.get("To")) {
                    if (address.equals(to.get("Address").stringValue())) found.add(m);
                }
            }
            return found;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    JsonNode get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
            "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path)).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), path);
        return JSON.readTree(response.body());
    }

    // ---------- TC-01 / TC-02 ----------

    @Test
    void tc01tc02PendingInvitationIsDeliveredAutomaticallyToMailpitAndMarkedSent() throws Exception {
        String to = recipient("owner");
        var f = invitation(to, Duration.ofHours(48));
        UUID id = consume(f);

        await("SENT", () -> "SENT".equals(status(id)));
        Map<String, Object> r = row(id);
        assertEquals(1, r.get("attempts"));
        assertNotNull(r.get("sent_at"));
        assertNull(r.get("claim_id"));
        assertFalse(hasProtectedData(id), "payload sensible eliminado tras la aceptación");

        List<JsonNode> captured = messagesTo(to);
        assertEquals(1, captured.size(), "Mailpit capturó exactamente un correo");
        JsonNode summary = captured.get(0);
        assertEquals("<" + summary.get("MessageID").stringValue() + ">", r.get("smtp_message_id"),
            "Message-ID registrado = capturado");
        JsonNode message = get("/api/v1/message/" + summary.get("ID").stringValue());
        String html = message.get("HTML").stringValue();
        String text = message.get("Text").stringValue();
        String link = "http://localhost:3000/invitations/accept#invitationId=" + f.invitationId() + "&token=" + f.rawToken();

        assertEquals("notifications@sanigest.local", message.get("From").get("Address").stringValue());
        assertEquals(to, message.get("To").get(0).get("Address").stringValue());
        assertEquals(1, message.get("To").size());
        assertEquals("Has sido invitado a Comercial del Caribe en SaniGest", message.get("Subject").stringValue());
        assertTrue(html.contains("Comercial del Caribe") && text.contains("Comercial del Caribe"), "empresa");
        assertTrue(html.contains("Cajero") && text.contains("Rol asignado: Cajero"), "rol");
        assertTrue(html.contains("de diciembre de 2026") && text.contains("de diciembre de 2026"), "expiración");
        assertTrue(html.contains("href=\"" + link.replace("&", "&amp;") + "\""), "botón con el enlace sintético");
        assertTrue(text.contains(link), "texto con el enlace sintético");
        String sentToken = text.substring(text.indexOf("&token=") + 7).split("\\s")[0];
        assertEquals(InvitationEventFixtures.sha256Hex(f.rawToken()), InvitationEventFixtures.sha256Hex(sentToken),
            "el token del enlace enviado corresponde al hash del token original");

        log.info("TC-01/02 Mailpit: id={}, messageId={}, to={}, subject={}", summary.get("ID").stringValue(),
            summary.get("MessageID").stringValue(), to, summary.get("Subject").stringValue());
    }

    // ---------- TC-03 / TC-04 ----------

    @Test
    void tc03tc04MailpitOutageSchedulesRetriesAndDeliveryResumesAfterRecovery() throws Exception {
        proxy().down();
        String to = recipient("accountant");
        UUID id = consume(invitation(to, Duration.ofHours(48))); // el Inbox registra aunque SMTP esté caído

        await("reintento programado", () -> {
            Map<String, Object> r = row(id);
            return "PENDING".equals(r.get("status")) && ((Integer) r.get("attempts")) >= 2;
        });
        Map<String, Object> r = row(id);
        assertEquals("MAIL_CONNECTION_FAILED", r.get("last_error_code"));
        assertNull(r.get("sent_at"), "no se marca SENT");
        assertNull(r.get("delivery_started_at"), "no aceptación cierta");
        assertTrue(hasProtectedData(id), "material disponible para el próximo intento");
        assertTrue(messagesTo(to).isEmpty());
        assertTrue(registry.find("sanigest.notification.delivery.retry").tag("reason", "MAIL_CONNECTION_FAILED")
            .counter().count() >= 1);
        assertEquals("127.0.0.1", mailSender.getHost(), "nunca se cambia a otro servidor");
        assertTrue(List.of("localhost", "127.0.0.1", "mailpit").contains(mailProperties.getHost()));

        proxy().up();
        await("SENT tras la recuperación", () -> "SENT".equals(status(id)));
        assertEquals(1, messagesTo(to).size());
        assertFalse(hasProtectedData(id));
    }

    // ---------- TC-05 ----------

    @Test
    void tc05InvitationExpiringDuringAnOutageIsNeverSent() throws Exception {
        proxy().down();
        String to = recipient("cashier");
        UUID id = consume(invitation(to, Duration.ofSeconds(63))); // vence ~3 s después de registrarse

        await("EXPIRED", () -> "EXPIRED".equals(status(id)));
        proxy().up();
        TimeUnit.SECONDS.sleep(1);
        Map<String, Object> r = row(id);
        assertEquals("EXPIRED", r.get("status"));
        assertNull(r.get("sent_at"));
        assertFalse(hasProtectedData(id), "material innecesario eliminado");
        assertTrue(messagesTo(to).isEmpty(), "nunca se envió");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM inbox_events WHERE event_id = (SELECT source_event_id "
            + "FROM notifications WHERE id = ?)", Integer.class, id), "historial conservado");
    }

    // ---------- TC-06 ----------

    @Test
    void tc06DuplicatedEventProducesOneNotificationAndOneEmail() throws Exception {
        String to = recipient("admin");
        var f = invitation(to, Duration.ofHours(48));
        UUID id = consume(f);
        assertEquals(InboxProcessingResult.DUPLICATE, InboxDeliveries.deliver(validator, inbox, f.json(), clock.instant()));
        await("SENT", () -> "SENT".equals(status(id)));
        assertEquals(InboxProcessingResult.DUPLICATE, InboxDeliveries.deliver(validator, inbox, f.json(), clock.instant()));

        TimeUnit.SECONDS.sleep(2); // varias rondas del scheduler
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notifications WHERE source_event_id = ?", Integer.class,
            f.eventId()));
        assertEquals(1, messagesTo(to).size(), "un solo correo en condiciones normales (no prueba exactly-once ante fallos)");
        assertEquals("SENT", status(id));
    }

    @Test
    void workerRunsOnlyAgainstTheLocalCaptureServer() {
        assertTrue(worker.acceptingWork());
        assertTrue(worker.inFlight() >= 0);
        assertEquals(proxy().port(), mailSender.getPort());
    }
}
