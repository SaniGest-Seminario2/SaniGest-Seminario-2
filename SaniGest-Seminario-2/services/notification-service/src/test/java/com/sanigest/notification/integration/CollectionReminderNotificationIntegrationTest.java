package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.contract.billing.event.CollectionReminderEvent.Document;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.CollectionReminderEventValidator;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

/** {@code billing.collection.reminder} v1: validator → Inbox → rendered email, against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class CollectionReminderNotificationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final AtomicLong OFFSETS = new AtomicLong();
    static final Document OVERDUE = new Document("A <1>", "2026-12-10", "1000.00");
    static final Document CURRENT = new Document("FAC-000007", "2027-01-25", "180.50");

    @Autowired CollectionReminderEventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationPayloadRepository payloads;
    @Autowired NotificationRendererRegistry renderers;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications");
    }

    private static CollectionReminderEvent event(String companyEmail, String taxId, String total, List<Document> documents) {
        return event(companyEmail, taxId, total, documents, null);
    }

    private static CollectionReminderEvent event(String companyEmail, String taxId, String total, List<Document> documents,
            String language) {
        return CollectionReminderEvent.of(Instant.parse("2027-01-25T14:00:00Z"), new CollectionReminderEvent.Data(
            UUID.randomUUID(), 42, "2027-01-25", "Comercial Duarte SRL", "Compras@Duarte.example", "Ferretería <Central>",
            companyEmail, taxId, documents, total, language));
    }

    private InboxProcessingResult deliver(String json) {
        var metadata = new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.REMINDER_CONSUMER_NAME,
            CollectionReminderEvent.DEFAULT_TOPIC, 0, OFFSETS.incrementAndGet(), Instant.now(), Instant.now(),
            EventFingerprint.sha256Hex(json), json.getBytes(StandardCharsets.UTF_8).length);
        return inbox.process(validator.validate(json, null), metadata);
    }

    private RenderedEmail delivered(CollectionReminderEvent event) {
        String json = JSON.writeValueAsString(event);
        assertEquals(InboxProcessingResult.PROCESSED, deliver(json));
        assertEquals(InboxProcessingResult.DUPLICATE, deliver(json));
        var all = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(event.eventId());
        assertEquals(1, all.size());
        var notification = all.getFirst();
        assertEquals(NotificationType.COLLECTION_REMINDER, notification.getType());
        assertEquals("compras@duarte.example", notification.getRecipient());
        return renderers.render(NotificationDeliveryData.of(notification,
            payloads.findById(notification.getId()).orElseThrow()), null);
    }

    @Test
    void theEmailListsEachAccountAndTheTotal() {
        var email = delivered(event("Ventas@central.example", "131000009", "1180.50", List.of(OVERDUE, CURRENT)));

        assertEquals("Recordatorio de pago de Ferretería <Central>", email.subject());
        assertEquals("""
            Recordatorio de pago de Ferretería <Central> (RNC 131-00000-9)

            Hola, Comercial Duarte SRL:

            Ferretería <Central> le recuerda que tiene 2 pagos pendientes.

            A <1> · venció el 10/12/2026 · RD$ 1,000.00
            FAC-000007 · vence el 25/01/2027 · RD$ 180.50

            Total: RD$ 1,180.50

            Si ya realizó el pago o tiene alguna consulta, responda a este correo o escriba a ventas@central.example.

            --
            Enviado por SaniGest en nombre de Ferretería <Central>.
            """, email.textBody().replace("\r\n", "\n"));
        assertTrue(email.htmlBody().contains("A &lt;1&gt; · venció el 10/12/2026"));
        assertFalse(email.htmlBody().contains("<Central>"));
        assertFalse(email.htmlBody().contains(" th:"));
    }

    @Test
    void aCompanyThatWorksInEnglishWritesEverythingInEnglish() {
        var email = delivered(event("Ventas@central.example", "131000009", "1180.50", List.of(OVERDUE, CURRENT), "en-US"));

        assertEquals("Payment reminder from Ferretería <Central>", email.subject());
        assertEquals("""
            Payment reminder from Ferretería <Central> (RNC 131-00000-9)

            Hello Comercial Duarte SRL,

            Ferretería <Central> reminds you that you have 2 outstanding payments.

            A <1> · was due on 10/12/2026 · RD$ 1,000.00
            FAC-000007 · due on 25/01/2027 · RD$ 180.50

            Total: RD$ 1,180.50

            If you have already paid or have any questions, reply to this email or write to ventas@central.example.

            --
            Sent by SaniGest on behalf of Ferretería <Central>.
            """, email.textBody().replace("\r\n", "\n"));
        assertTrue(email.htmlBody().contains("<html lang=\"en\">"));
        assertTrue(delivered(event(null, null, "1000.00", List.of(OVERDUE), "en-US")).textBody()
            .contains("reminds you that you have an overdue payment."));
    }

    @Test
    void withoutALanguageTheEmailIsTheSameAsInSpanish() {
        var before = delivered(event(null, null, "1000.00", List.of(OVERDUE)));
        var spanish = delivered(event(null, null, "1000.00", List.of(OVERDUE), "es-DO"));
        assertEquals(List.of(before.subject(), before.textBody(), before.htmlBody()),
            List.of(spanish.subject(), spanish.textBody(), spanish.htmlBody()));
        String json = JSON.writeValueAsString(event(null, null, "1000.00", List.of(OVERDUE)));
        assertEquals(validator.validate(json, null).fingerprint(), validator.validate(json.replace(",\"language\":null", ""), null).fingerprint());
    }

    @Test
    void withoutCompanyEmailItDoesNotInviteToReply() {
        var email = delivered(event(null, null, "1000.00", List.of(OVERDUE)));
        assertTrue(email.textBody().contains("le recuerda que tiene un pago vencido."));
        assertTrue(email.textBody().contains("comuníquese con Ferretería <Central>."));
        assertFalse(email.textBody().contains("responda a este correo"));
    }

    @Test
    void theLongestListFits() {
        var documents = IntStream.range(0, CollectionReminderEvent.MAX_DOCUMENTS)
            .mapToObj(index -> new Document("N".repeat(18) + (10 + index), "2026-12-10", "999999999999.99")).toList();
        assertTrue(delivered(event(null, null, "24999999999999.75", documents)).htmlBody().contains("N".repeat(18) + "34"));
    }

    @Test
    void invalidEventsAreRejected() {
        String json = JSON.writeValueAsString(event(null, null, "1000.00", List.of(OVERDUE)));
        assertEquals("INVALID_AMOUNT", code(json.replace("\"balance\":\"1000.00\"", "\"balance\":\"1,000\"")));
        assertEquals("INVALID_DATE", code(json.replace("2026-12-10", "2026-13-10")));
        assertEquals("INVALID_DOCUMENT_NUMBER", code(json.replace("A <1>", " ")));
        assertEquals("INVALID_RECIPIENT", code(json.replace("Compras@Duarte.example", "compras")));
        assertEquals("INVALID_FIELD:data.language", code(json.replace("\"language\":null", "\"language\":\"../en\"")));
        assertEquals("INVALID_DOCUMENTS", code(json.replaceAll("\"documents\":\\[.*?]", "\"documents\":[]")));
        assertEquals("UNSUPPORTED_EVENT_VERSION", code(json.replace("\"eventVersion\":1", "\"eventVersion\":2")));
    }

    private String code(String json) {
        return assertThrows(InvalidEventException.class, () -> validator.validate(json, null)).code();
    }
}
