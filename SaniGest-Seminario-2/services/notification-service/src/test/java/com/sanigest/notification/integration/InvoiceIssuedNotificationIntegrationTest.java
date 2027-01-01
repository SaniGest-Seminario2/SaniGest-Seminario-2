package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.InvoiceIssuedEventValidator;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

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
 * {@code billing.invoice.issued} v1 through the same path as the consumer (validator → Inbox) and then the
 * email rendered from what was stored, against a real PostgreSQL.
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
        return event(invoiceId, ncf, footer, null, null);
    }

    static InvoiceIssuedEvent event(UUID invoiceId, String ncf, String footer, String companyTaxId,
            InvoiceIssuedEvent.Electronic electronic) {
        return event(invoiceId, ncf, footer, companyTaxId, electronic, "1180.00", null);
    }

    static InvoiceIssuedEvent event(UUID invoiceId, String ncf, String footer, String companyTaxId,
            InvoiceIssuedEvent.Electronic electronic, String total, String addedTaxes) {
        return event(invoiceId, ncf, footer, companyTaxId, electronic, total, addedTaxes, null);
    }

    static InvoiceIssuedEvent event(UUID invoiceId, String ncf, String footer, String companyTaxId,
            InvoiceIssuedEvent.Electronic electronic, String total, String addedTaxes, String language) {
        return InvoiceIssuedEvent.of(Instant.parse("2026-12-23T14:00:00Z"), new InvoiceIssuedEvent.Data(invoiceId, 42,
            "FAC-000007", ncf, "2026-12-23", "2027-01-22", InvoiceIssuedEvent.PaymentCondition.CREDIT, "1000.00",
            "0.00", "180.00", total, "Comercial Duarte SRL", "Compras@Duarte.example", "Ferretería <Central>",
            "ventas@central.example", footer, companyTaxId, electronic, addedTaxes, language));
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
        var notification = all.getFirst();
        assertEquals(NotificationType.INVOICE_ISSUED, notification.getType());
        assertEquals(NotificationStatus.PENDING, notification.getStatus());
        assertEquals("compras@duarte.example", notification.getRecipient());
        assertEquals(invoiceId.toString(), notification.getReferenceId());
        assertNull(notification.getExpiresAt());

        var email = renderers.render(NotificationDeliveryData.of(notification,
            payloads.findById(notification.getId()).orElseThrow()), null);
        assertEquals("Factura FAC-000007 de Ferretería <Central>", email.subject());
        assertTrue(email.textBody().contains("NCF B0100000007"));
        assertTrue(email.textBody().contains("RD$ 1,180.00"));
        assertTrue(email.textBody().contains("Crédito, vence el 22 de enero de 2027"));
        assertTrue(email.textBody().contains("escriba a ventas@central.example"));
        assertTrue(email.textBody().contains("Gracias por su compra"));
        assertTrue(email.htmlBody().contains("Ferretería &lt;Central&gt;"), "escaped HTML");
        assertFalse(email.htmlBody().contains("<Central>"));
    }

    @Test
    void optionalFieldsFallBackToNeutralTexts() {
        var invoiceId = UUID.randomUUID();
        assertEquals(InboxProcessingResult.PROCESSED, deliver(JSON.writeValueAsString(event(invoiceId, null, null))));
        var notification =
            notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(InvoiceIssuedEvent.eventIdFor(invoiceId))
            .getFirst();

        var email = renderers.render(NotificationDeliveryData.of(notification,
            payloads.findById(notification.getId()).orElseThrow()), null);
        assertTrue(email.textBody().contains("Sin comprobante fiscal"));
        assertTrue(email.textBody().contains("Gracias por su preferencia."));
    }

    private com.sanigest.notification.dtos.RenderedEmail delivered(InvoiceIssuedEvent event) {
        assertEquals(InboxProcessingResult.PROCESSED, deliver(JSON.writeValueAsString(event)));
        var notification = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(event.eventId()).getFirst();
        return renderers.render(NotificationDeliveryData.of(notification,
            payloads.findById(notification.getId()).orElseThrow()), null);
    }

    @Test
    void anInvoiceWithoutAReceiptGoesOutInTheLanguageOfItsEvent() {
        var email = delivered(event(UUID.randomUUID(), null, null, null, null, "1280.00", "100.00", "en-US"));
        assertEquals("Invoice FAC-000007 from Ferretería <Central>", email.subject());
        for (String expected : new String[] {"Hello Comercial Duarte SRL,", "has issued you invoice FAC-000007.", "Tax receipt: No tax receipt",
                "Issue date: December 23, 2026", "Payment terms: Credit, due on January 22, 2027", "Tip and other taxes: RD$ 100.00",
                "write to ventas@central.example.", "Thank you for your business."}) {
            assertTrue(email.textBody().contains(expected), expected + "\n" + email.textBody());
        }
        assertTrue(email.htmlBody().contains("<html lang=\"en\">"));
    }

    @Test
    void anElectronicInvoiceCarriesItsSealAndTheQrInsideTheEmail() throws Exception {
        String url = "https://dgii-simulada.invalid/ConsultaTimbre?RncEmisor=131000009&ENCF=E310000000001";
        var email = delivered(event(UUID.randomUUID(), "E310000000001", null, "131000009",
            new InvoiceIssuedEvent.Electronic("A1B2C3", url, Instant.parse("2026-12-23T14:15:16Z"), true)));

        assertTrue(email.textBody().startsWith("Factura FAC-000007 de Ferretería <Central> (RNC 131-00000-9)"));
        for (String expected : new String[] {"Factura de prueba, sin validez fiscal", "e-NCF E310000000001",
                "Verificar en la DGII: " + url, "Código de seguridad: A1B2C3", "Fecha de firma: 23/12/2026 10:15:16"}) {
            assertTrue(email.textBody().contains(expected), expected);
        }
        assertTrue(email.htmlBody().contains("src=\"cid:qr-dgii\""));
        assertTrue(email.htmlBody().contains("RNC 131-00000-9"));
        assertFalse(email.htmlBody().contains(" th:"));

        assertEquals("qr-dgii", email.image().contentId());
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(email.image().png()));
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        var decoded = new com.google.zxing.qrcode.QRCodeReader().decode(new com.google.zxing.BinaryBitmap(
            new com.google.zxing.common.HybridBinarizer(new com.google.zxing.RGBLuminanceSource(image.getWidth(),
                image.getHeight(), pixels))));
        assertEquals(url, decoded.getText());
    }

    @Test
    void aTraditionalInvoiceShowsTheTaxIdButNoSeal() {
        var email = delivered(event(UUID.randomUUID(), "B0100000007", null, "00100000008", null));
        assertTrue(email.htmlBody().contains("Cédula 001-0000000-8"));
        assertFalse(email.htmlBody().contains("<img"));
        assertFalse(email.textBody().contains("DGII"));
        assertFalse(email.textBody().contains("sin validez fiscal"));
        assertNull(email.image());
    }

    @Test
    void theTipAndOtherTaxesAreShownOnlyWhenTheInvoiceHasThem() {
        var with = delivered(event(UUID.randomUUID(), null, null, null, null, "1280.00", "100.00"));
        assertTrue(with.textBody().contains("ITBIS:     RD$ 180.00\nPropina y otros impuestos: RD$ 100.00\nTotal:     RD$ 1,280.00"),
            with.textBody());
        assertTrue(with.htmlBody().contains("Propina y otros impuestos"));
        var without = delivered(event(UUID.randomUUID(), null, null));
        assertTrue(without.textBody().contains("ITBIS:     RD$ 180.00\nTotal:     RD$ 1,180.00"), without.textBody());
        assertFalse(without.htmlBody().contains("Propina"));
    }

    @Test
    void theNewFieldsDoNotChangeTheFingerprintOfOlderEvents() {
        String json = JSON.writeValueAsString(event(UUID.randomUUID(), null, null));
        String older = json.replace(",\"companyTaxId\":null", "").replace(",\"electronic\":null", "")
            .replace(",\"addedTaxes\":null", "").replace(",\"language\":null", "");
        assertNotEquals(json, older);
        assertEquals(validator.validate(json, null).fingerprint(), validator.validate(older, null).fingerprint());
    }

    @Test
    void anUnsafeQrAddressIsRejected() {
        var seal = new InvoiceIssuedEvent.Electronic("A1B2C3", "http://dgii.example/x", null, false);
        String json = JSON.writeValueAsString(event(UUID.randomUUID(), null, null, null, seal));
        assertEquals("INVALID_ELECTRONIC_SEAL",
            assertThrows(InvalidEventException.class, () -> validator.validate(json, null)).code());
    }

    @Test
    void malformedAmountIsRejectedAsIdentifiable() {
        String json = JSON.writeValueAsString(event(UUID.randomUUID(), null, null)).replace("\"1180.00\"", "\"1.180\"");
        var exception = assertThrows(InvalidEventException.class, () -> validator.validate(json, null));
        assertEquals("INVALID_AMOUNT", exception.code());
        assertNotNull(exception.identified());
    }

    @Test
    void invitationEventsAreNotAcceptedOnTheInvoiceTopic() {
        var exception = assertThrows(InvalidEventException.class, () -> validator.validate(
            "{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"company.invitation.created\"}", null));
        assertEquals("UNSUPPORTED_EVENT_TYPE", exception.code());
    }
}
