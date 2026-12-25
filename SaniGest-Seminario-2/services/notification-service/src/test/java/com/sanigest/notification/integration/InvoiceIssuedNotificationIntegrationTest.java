package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.templates.NotificationRendererRegistry;
import com.sanigest.notification.validation.InvoiceIssuedEventValidator;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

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

/**
 * {@code billing.invoice.issued} v1 por el mismo camino que el consumidor (validador → Inbox) y luego el correo
 * renderizado desde lo guardado, contra PostgreSQL real.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class InvoiceIssuedNotificationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final AtomicLong OFFSETS = new AtomicLong();

    @Autowired InvoiceIssuedEventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationPayloadRepository payloads;
    @Autowired NotificationRendererRegistry renderers;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications");
    }

    static InvoiceIssuedEvent event(UUID invoiceId, String ncf, String footer) {
        return InvoiceIssuedEvent.of(Instant.parse("2026-12-23T14:00:00Z"), new InvoiceIssuedEvent.Data(invoiceId, 42,
            "FAC-000007", ncf, "2026-12-23", "2027-01-22", InvoiceIssuedEvent.PaymentCondition.CREDIT, "1000.00",
            "0.00", "180.00", "1180.00", "Comercial Duarte SRL", "Compras@Duarte.example", "Ferretería <Central>",
            "ventas@central.example", footer));
    }

    private InboxProcessingResult deliver(String json) {
        var metadata = new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.INVOICE_CONSUMER_NAME,
            InvoiceIssuedEvent.DEFAULT_TOPIC, 0, OFFSETS.incrementAndGet(), Instant.now(), Instant.now(),
            EventFingerprint.sha256Hex(json), json.getBytes(StandardCharsets.UTF_8).length);
        return inbox.process(validator.validate(json, null), metadata);
    }

    @Test
    void issuedInvoiceBecomesAPendingEmailWithTheInvoiceSummary() {
        var invoiceId = UUID.randomUUID();
        String json = JSON.writeValueAsString(event(invoiceId, "B0100000007", "Gracias por su compra"));

        assertEquals(InboxProcessingResult.PROCESSED, deliver(json));
        assertEquals(InboxProcessingResult.DUPLICATE, deliver(json));

        var all = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(InvoiceIssuedEvent.eventIdFor(invoiceId));
        assertEquals(1, all.size());
        var n = all.getFirst();
        assertEquals(NotificationType.INVOICE_ISSUED, n.getType());
        assertEquals(NotificationStatus.PENDING, n.getStatus());
        assertEquals("compras@duarte.example", n.getRecipient());
        assertEquals(invoiceId.toString(), n.getReferenceId());
        assertNull(n.getExpiresAt());

        var email = renderers.render(NotificationDeliveryData.of(n, payloads.findById(n.getId()).orElseThrow()), null);
        assertEquals("Factura FAC-000007 de Ferretería <Central>", email.subject());
        assertTrue(email.textBody().contains("NCF B0100000007"));
        assertTrue(email.textBody().contains("RD$ 1,180.00"));
        assertTrue(email.textBody().contains("Crédito, vence el 22 de enero de 2027"));
        assertTrue(email.textBody().contains("escriba a ventas@central.example"));
        assertTrue(email.textBody().contains("Gracias por su compra"));
        assertTrue(email.htmlBody().contains("Ferretería &lt;Central&gt;"), "HTML escapado");
        assertFalse(email.htmlBody().contains("<Central>"));
    }

    @Test
    void optionalFieldsFallBackToNeutralTexts() {
        var invoiceId = UUID.randomUUID();
        assertEquals(InboxProcessingResult.PROCESSED, deliver(JSON.writeValueAsString(event(invoiceId, null, null))));
        var n = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(InvoiceIssuedEvent.eventIdFor(invoiceId))
            .getFirst();

        var email = renderers.render(NotificationDeliveryData.of(n, payloads.findById(n.getId()).orElseThrow()), null);
        assertTrue(email.textBody().contains("Sin comprobante fiscal"));
        assertTrue(email.textBody().contains("Gracias por su preferencia."));
    }

    @Test
    void malformedAmountIsRejectedAsIdentifiable() {
        String json = JSON.writeValueAsString(event(UUID.randomUUID(), null, null)).replace("\"1180.00\"", "\"1.180\"");
        var e = assertThrows(InvalidEventException.class, () -> validator.validate(json, null));
        assertEquals("INVALID_AMOUNT", e.code());
        assertNotNull(e.identified());
    }

    @Test
    void invitationEventsAreNotAcceptedOnTheInvoiceTopic() {
        var e = assertThrows(InvalidEventException.class, () -> validator.validate(
            "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"company.invitation.created\"}", null));
        assertEquals("UNSUPPORTED_EVENT_TYPE", e.code());
    }
}
