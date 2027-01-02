package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.SubscriptionNoticeEventValidator;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

/** {@code company.subscription.notice} v1 through the consumer's path up to the email, against a real PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class SubscriptionNoticeIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final AtomicLong OFFSETS = new AtomicLong();

    @Autowired SubscriptionNoticeEventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationPayloadRepository payloads;
    @Autowired NotificationRendererRegistry renderers;

    private static SubscriptionNoticeEvent event(Kind kind) {
        boolean payment = kind == Kind.PAYMENT_APPROVED || kind == Kind.RENEWAL_DECLINED;
        return SubscriptionNoticeEvent.of(UUID.randomUUID(), Instant.parse("2027-01-21T15:00:00Z"),
            new SubscriptionNoticeEvent.Data(42, kind, "Ferretería <Central>", "Dueno@Central.example", "PRO",
                Instant.parse("2027-01-24T15:00:00Z"), payment ? "3500.00" : null,
                payment ? "Visa terminada en 4242" : null, kind == Kind.RENEWAL_DECLINED ? "Fondos insuficientes" : null));
    }

    private InboxProcessingResult deliver(String json) {
        var metadata = new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.SUBSCRIPTION_CONSUMER_NAME,
            SubscriptionNoticeEvent.DEFAULT_TOPIC, 0, OFFSETS.incrementAndGet(), Instant.now(), Instant.now(),
            EventFingerprint.sha256Hex(json), json.getBytes(StandardCharsets.UTF_8).length);
        return inbox.process(validator.validate(json, null), metadata);
    }

    private RenderedEmail delivered(SubscriptionNoticeEvent event) {
        String json = JSON.writeValueAsString(event);
        assertEquals(InboxProcessingResult.PROCESSED, deliver(json));
        assertEquals(InboxProcessingResult.DUPLICATE, deliver(json));
        var all = notifications.findBySourceEventIdOrderByCreatedAtAscIdAsc(event.eventId());
        assertEquals(1, all.size());
        var notification = all.getFirst();
        assertEquals(NotificationType.SUBSCRIPTION_NOTICE, notification.getType());
        assertEquals("dueno@central.example", notification.getRecipient());
        return renderers.render(NotificationDeliveryData.of(notification,
            payloads.findById(notification.getId()).orElseThrow()), null);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, mode = EnumSource.Mode.EXCLUDE, names = "SUPPORT_REQUEST")
    void everyNoticeBecomesAnEmailWithALinkToTheSubscription(Kind kind) {
        var email = delivered(event(kind));
        assertTrue(email.subject().contains("Ferretería <Central>"));
        assertTrue(email.textBody().contains("24 de enero de 2027, 11:00"), email.textBody());
        assertFalse(email.textBody().contains(".."), email.textBody());
        assertTrue(email.textBody().contains("Plan: Pro"));
        assertTrue(email.textBody().contains("http://localhost:3000/team/subscription"));
        assertTrue(email.htmlBody().contains("href=\"http://localhost:3000/team/subscription\""));
        assertTrue(email.htmlBody().contains("Ferretería &lt;Central&gt;"), "escaped HTML");
        assertFalse(email.htmlBody().contains(" th:"));
        assertNull(email.replyTo());
        assertFalse(email.textBody().contains("Abrir la ficha"));
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, mode = EnumSource.Mode.EXCLUDE, names = "SUPPORT_REQUEST")
    void everyNoticeCanBeInEnglish(Kind kind) {
        boolean payment = kind == Kind.PAYMENT_APPROVED || kind == Kind.RENEWAL_DECLINED;
        var email = delivered(SubscriptionNoticeEvent.of(UUID.randomUUID(), Instant.parse("2027-01-21T15:00:00Z"),
            new SubscriptionNoticeEvent.Data(42, kind, "Central <Hardware>", "Dueno@Central.example", "BASIC",
                Instant.parse("2027-01-24T15:00:00Z"), payment ? "1500.00" : null, payment ? "Visa ending in 4242" : null,
                kind == Kind.RENEWAL_DECLINED ? "Insufficient funds" : null, null, null, "en-US")));
        assertTrue(email.subject().contains("Central <Hardware>"));
        assertTrue(email.textBody().contains("January 24, 2027, 11:00 AM"), email.textBody());
        assertTrue(email.textBody().contains("Plan: Basic"));
        assertEquals(payment, email.textBody().contains("Amount: RD$ 1,500.00"));
        assertTrue(email.htmlBody().contains("<html lang=\"en\">"));
        String visible = email.subject() + email.textBody() + email.htmlBody();
        for (String spanish : new String[] {"empresa", "Empresa", "Tarjeta", "Importe", "correo", "suscripción", "prueba"}) {
            assertFalse(visible.contains(spanish), spanish);
        }
    }

    private static SubscriptionNoticeEvent supportRequest(String message, String replyTo) {
        return SubscriptionNoticeEvent.of(UUID.randomUUID(), Instant.parse("2027-01-21T15:00:00Z"),
            new SubscriptionNoticeEvent.Data(42, Kind.SUPPORT_REQUEST, "Ferretería <Central>", "Dueno@Central.example", "PRO",
                Instant.parse("2027-01-24T15:00:00Z"), null, null, null, message, replyTo));
    }

    @Test
    void aMessageForSaniGestIsAnsweredToWhoWroteIt() {
        var email = delivered(supportRequest("Hola <b>:\n¿por qué me suspendieron?", "Ana@Cliente.example"));
        assertEquals("Mensaje de Ferretería <Central>", email.subject());
        assertEquals("ana@cliente.example", email.replyTo());
        assertTrue(email.textBody().contains("Hola <b>:\n¿por qué me suspendieron?"), email.textBody());
        assertTrue(email.htmlBody().contains("Hola &lt;b&gt;:"), "escaped HTML");
        assertTrue(email.htmlBody().contains("href=\"http://localhost:3000/platform/companies/42\""));
        assertFalse(email.textBody().contains("no respondas"), email.textBody());
        assertFalse(email.htmlBody().contains("no respondas"));
    }

    @Test
    void aSupportMessageNeedsItsTextAndAValidReplyAddress() {
        for (var bad : new SubscriptionNoticeEvent[] {supportRequest(null, "ana@cliente.example"),
                supportRequest("Hola\u0000", "ana@cliente.example"), supportRequest("Hola", null), supportRequest("Hola", "ana")}) {
            assertThrows(InvalidEventException.class, () -> validator.validate(JSON.writeValueAsString(bad), null));
        }
    }

    @Test
    void aDeclinedRenewalSaysHowMuchWhichCardAndWhy() {
        String text = delivered(event(Kind.RENEWAL_DECLINED)).textBody();
        for (String expected : new String[] {"Importe: RD$ 3,500.00", "Tarjeta: Visa terminada en 4242",
                "Motivo del rechazo: Fondos insuficientes"}) {
            assertTrue(text.contains(expected), expected);
        }
        assertFalse(delivered(event(Kind.TRIAL_ENDING)).textBody().contains("Importe"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"kind\":\"PAYMENT_APPROVED\"|\"kind\":\"OTHER\"|INVALID_KIND",
        "\"plan\":\"PRO\"|\"plan\":\"GOLD\"|INVALID_PLAN",
        "\"3500.00\"|\"3.500\"|INVALID_AMOUNT",
        "\"aggregateId\":\"42\"|\"aggregateId\":\"43\"|AGGREGATE_ID_MISMATCH",
        "Dueno@Central.example|no-es-un-correo|INVALID_RECIPIENT",
        "company.subscription.notice|company.invitation.created|UNSUPPORTED_EVENT_TYPE"})
    void malformedNoticesAreRejected(String from, String to, String code) {
        String json = JSON.writeValueAsString(event(Kind.PAYMENT_APPROVED));
        assertTrue(json.contains(from), json);
        assertEquals(code, assertThrows(InvalidEventException.class,
            () -> validator.validate(json.replace(from, to), null)).code());
    }
}
