package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.sanigest.notification.config.ClockConfig;
import com.sanigest.notification.config.MailConfiguration;
import com.sanigest.notification.config.NotificationTemplateConfiguration;
import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.mail.EmailSender;
import com.sanigest.notification.mail.SmtpEmailSender;
import com.sanigest.notification.metrics.EmailDeliveryMetrics;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.SecurityTestAccess;
import com.sanigest.notification.support.ConsumedInvitations;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.templates.renderer.CompanyInvitationEmailRenderer;
import com.sanigest.notification.utils.builder.InvitationLinkBuilder;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import java.io.ByteArrayInputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.util.ClassUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.thymeleaf.templatemode.TemplateMode;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * §26: real SMTP delivery against Mailpit (Testcontainers, isolated and ephemeral container; same image as compose.yml,
 * {@code MAILPIT_VERSION} or {@code latest}). The messages are inspected with Mailpit's REST API and located by their
 * Message-ID (the inbox is never cleared). Only dummy example.com addresses and synthetic test tokens.
 * Without Keycloak, PostgreSQL or Kafka.
 */
@Testcontainers
class MailpitEmailIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(MailpitEmailIntegrationTest.class);

    static final String IMAGE = "axllent/mailpit:" + Objects.requireNonNullElse(System.getenv("MAILPIT_VERSION"), "latest");
    static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    static final Instant EXPIRES = Instant.parse("2026-12-16T14:30:00Z");
    static final String EXPECTED_EXPIRATION = "16 de diciembre de 2026 a las 10:30 a.\u00A0m. (hora del Atlántico, GMT-4)";
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>(DockerImageName.parse(IMAGE))
        .withExposedPorts(1025, 8025)
        .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200));

    final HttpClient http = HttpClient.newHttpClient();
    MeterRegistry registry;
    String runId;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        runId = UUID.randomUUID().toString().substring(0, 8);
    }

    // ---------- TC-01 ----------

    @Test
    void tc01CapturesAMultipartAlternativeUtf8Message() throws Exception {
        String subject = "Invitación de prueba a SaniGest " + runId;
        String html = "<!DOCTYPE html>\n<html lang=\"es\"><body><h1>Prueba " + runId
            + "</h1><p>Contenido HTML</p></body></html>";
        String text = "Prueba " + runId + "\nContenido de texto plano\n";
        RenderedEmail email = new RenderedEmail(UUID.randomUUID(), template(), "accountant@example.com", subject, html, text);

        EmailDeliveryResult result = sender(mailpitSender(), props(true)).send(email);

        assertEquals(MailDeliveryMode.CAPTURE, result.mode());
        assertEquals(NOW, result.acceptedAt());
        JsonNode summary = awaitMessage(result.messageId());
        JsonNode message = get("/api/v1/message/" + summary.get("ID").stringValue());

        assertEquals("notifications@sanigest.local", message.get("From").get("Address").stringValue());
        assertEquals("SaniGest", message.get("From").get("Name").stringValue());
        assertEquals(1, message.get("To").size());
        assertEquals("accountant@example.com", message.get("To").get(0).get("Address").stringValue());
        assertTrue(isEmpty(message.get("Cc")) && isEmpty(message.get("Bcc")) && isEmpty(message.get("ReplyTo")));
        assertEquals(subject, message.get("Subject").stringValue());
        assertEquals(normalize(html), normalize(message.get("HTML").stringValue()));
        assertEquals(normalize(text), normalize(message.get("Text").stringValue()));
        assertTrue(isEmpty(message.get("Attachments")));

        // Real MIME structure exactly as Mailpit received it.
        MimeMessage raw = raw(summary.get("ID").stringValue());
        assertEquals(result.messageId(), raw.getMessageID(), "JavaMailSenderImpl keeps its own Message-ID");
        assertEquals("1.0", raw.getHeader("MIME-Version")[0]);
        assertEquals(java.util.Date.from(NOW), raw.getSentDate());
        assertTrue(raw.getContentType().startsWith("multipart/alternative"), raw.getContentType());
        var parts = (MimeMultipart) raw.getContent();
        assertEquals(2, parts.getCount());
        assertTrue(parts.getBodyPart(0).isMimeType("text/plain"));
        assertTrue(parts.getBodyPart(1).isMimeType("text/html"));
        assertTrue(parts.getBodyPart(0).getContentType().toUpperCase(Locale.ROOT).contains("CHARSET=UTF-8"));
        assertTrue(parts.getBodyPart(1).getContentType().toUpperCase(Locale.ROOT).contains("CHARSET=UTF-8"));
        assertNull(raw.getHeader("Bcc"));
        assertEquals(1.0, registry.get("sanigest.notification.email.accepted").tag("mode", "CAPTURE").counter().count());

        log.info("TC-01 captured by Mailpit: id={}, messageId={}, from={}, to={}, subject={}, size={}",
            summary.get("ID").stringValue(), summary.get("MessageID").stringValue(), summary.get("From"),
            summary.get("To"), summary.get("Subject").stringValue(), summary.get("Size"));
    }

    // ---------- TC-02 ----------

    @Test
    void tc02RealInvitationTemplateIsDeliveredIntactWithTheOriginalLink() throws Exception {
        var fixture = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, "accountant@example.com",
            "ACCOUNTANT", NOW.minusSeconds(60), EXPIRES, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY);
        String json = InvitationEventFixtures.mutate(fixture.json(),
            root -> InvitationEventFixtures.data(root).put("companyName", "Comercial del Caribe SRL"));
        var consumed = ConsumedInvitations.consume(json, NOW);
        RenderedEmail email = renderer(consumed).render(
            NotificationDeliveryData.of(consumed.notification(), consumed.payload()), null);

        EmailDeliveryResult result = sender(mailpitSender(), props(true)).send(email);

        JsonNode summary = awaitMessage(result.messageId());
        JsonNode message = get("/api/v1/message/" + summary.get("ID").stringValue());
        String html = message.get("HTML").stringValue();
        String text = message.get("Text").stringValue();
        String link = "http://localhost:3000/invitations/accept#invitationId=" + fixture.invitationId()
            + "&token=" + fixture.rawToken();

        assertEquals("Has sido invitado a Comercial del Caribe SRL en SaniGest", message.get("Subject").stringValue());
        assertEquals("accountant@example.com", message.get("To").get(0).get("Address").stringValue());
        assertEquals(normalize(email.htmlBody()), normalize(html), "HTML layout kept byte by byte (except CRLF)");
        assertEquals(normalize(email.textBody()), normalize(text));
        assertTrue(html.contains("Comercial del Caribe SRL") && text.contains("Comercial del Caribe SRL"));
        assertTrue(html.contains(">Contador</span>") && text.contains("Rol asignado: Contador"));
        assertTrue(html.contains(EXPECTED_EXPIRATION) && text.contains(EXPECTED_EXPIRATION));
        assertTrue(html.contains("href=\"" + link.replace("&", "&amp;") + "\""), "button with the expected link");
        assertTrue(normalize(text).contains("\n" + link + "\n"), "text with the equivalent link");

        log.info("TC-02 invitation captured by Mailpit: id={}, messageId={}, subject={}, htmlChars={}, textChars={}",
            summary.get("ID").stringValue(), summary.get("MessageID").stringValue(), summary.get("Subject").stringValue(),
            html.length(), text.length());
    }

    // ---------- TC-03 ----------

    @Test
    void tc03SpecialCharactersArriveIntact() throws Exception {
        String company = "Ñandú & \"Hermanos\" Distribuciones — Café Ü 東京 💼";
        String subject = "Invitación a " + company + " · € 1.250,00 · RD$ " + runId;
        String html = "<!DOCTYPE html>\n<html lang=\"es\"><body><p>" + company.replace("&", "&amp;").replace("\"", "&quot;")
            + "</p><p>Total: € 1.250,00 — RD$ 3.500 — ¥ — £ — ñ Ñ á é í ó ú ü</p></body></html>";
        String text = company + "\nTotal: € 1.250,00 — RD$ 3.500 — ¥ — £ — ñ Ñ á é í ó ú ü\n";
        var props = new NotificationMailProperties(true, MailDeliveryMode.CAPTURE, "notifications@sanigest.local",
            "SaniGest Notificación", List.of("localhost", "127.0.0.1", "mailpit"));

        EmailDeliveryResult result = sender(mailpitSender(), props)
            .send(new RenderedEmail(UUID.randomUUID(), template(), "owner@example.com", subject, html, text));

        JsonNode message = get("/api/v1/message/" + awaitMessage(result.messageId()).get("ID").stringValue());
        assertEquals(subject, message.get("Subject").stringValue());
        assertEquals("SaniGest Notificación", message.get("From").get("Name").stringValue());
        assertEquals(normalize(html), normalize(message.get("HTML").stringValue()));
        assertEquals(normalize(text), normalize(message.get("Text").stringValue()));
    }

    // ---------- TC-04 ----------

    @Test
    void tc04UnavailableSmtpIsAControlledTransientFailureWithoutRetriesOrFallback() throws Exception {
        int before = total();
        int closedPort;
        try (var serverSocket = new ServerSocket(0)) {
            closedPort = serverSocket.getLocalPort();
        }
        var impl = spy(mailSender(MAILPIT.getHost(), closedPort));

        var exception = assertThrows(MailDeliveryException.class,
            () -> sender(impl, props(true)).send(syntheticEmail("cashier@example.com")));

        assertEquals(MailDeliveryFailure.MAIL_CONNECTION_FAILED, exception.failure());
        assertTrue(exception.retryable());
        verify(impl, times(1)).send(any(MimeMessage.class));
        assertEquals(closedPort, impl.getPort(), "the server is not changed");
        assertEquals(MAILPIT.getHost(), impl.getHost());
        assertEquals(before, total(), "nothing reached Mailpit another way");
        assertThrows(Exception.class, () -> registry.get("sanigest.notification.email.accepted").counter(),
            "no false acceptance");
    }

    // ---------- TC-05 ----------

    @Test
    void tc05DisabledSendingOpensNoSmtpConnection() throws Exception {
        int before = total();
        var impl = spy(mailpitSender());
        var exception = assertThrows(MailDeliveryException.class,
            () -> sender(impl, props(false)).send(syntheticEmail("admin@example.com")));
        assertEquals(MailDeliveryFailure.MAIL_DISABLED, exception.failure());
        verify(impl, never()).createMimeMessage();
        verify(impl, never()).send(any(MimeMessage.class));
        assertEquals(before, total());
    }

    // ---------- TC-06 ----------

    @Test
    void tc06ExternalSmtpConfigurationIsRejectedBeforeConnecting() throws Exception {
        var impl = spy(mailSender("smtp.example.com", 587));
        var exception = assertThrows(MailDeliveryException.class,
            () -> sender(impl, props(true)).send(syntheticEmail("admin@example.com")));
        assertEquals(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, exception.failure());
        verify(impl, never()).send(any(MimeMessage.class));

        // Startup: Spring Boot's autoconfiguration with an external host does not bring up the context.
        bootRunner().withPropertyValues("spring.mail.host=smtp.example.com", "spring.mail.port=587")
            .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void springBootAutoconfiguredSenderDeliversToMailpit() throws Exception {
        bootRunner().withPropertyValues("spring.mail.host=" + MAILPIT.getHost(),
                "spring.mail.port=" + MAILPIT.getMappedPort(1025))
            .run(context -> {
                assertNull(context.getStartupFailure());
                assertInstanceOf(JavaMailSenderImpl.class, context.getBean(JavaMailSender.class),
                    "auto-configured JavaMailSender");
                EmailDeliveryResult result = context.getBean(EmailSender.class)
                    .send(syntheticEmail("accountant@example.com"));
                assertNotNull(awaitMessage(result.messageId()));
            });
    }

    // ---------- TC-07 / TC-08 ----------

    @Test
    void tc07SendsWithoutKeycloak() {
        assertFalse(ClassUtils.isPresent("org.keycloak.admin.client.Keycloak", null), "no Keycloak administration client");
        assertFalse(ClassUtils.isPresent("org.keycloak.representations.idm.UserRepresentation", null));
        for (var type : SmtpEmailSender.class.getConstructors()[0].getParameterTypes()) {
            assertFalse(type.getName().toLowerCase(Locale.ROOT).contains("keycloak"), type.getName());
        }
        // TC-01..TC-03 deliver to Mailpit in this same context, without a Keycloak container or credentials.
    }

    @Test
    void tc08KeycloakRealmUsesTheSameMailpitIndependently() throws Exception {
        Path realm = Path.of("..", "..", "infrastructure", "keycloak", "realm-sanigest.json");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(realm), "realm no disponible fuera del repositorio");
        JsonNode smtp = JSON.readTree(Files.readString(realm)).get("smtpServer");
        assertEquals("mailpit", smtp.get("host").stringValue());
        assertEquals("1025", smtp.get("port").stringValue());
        assertEquals("false", smtp.get("auth").stringValue());
        assertEquals("false", smtp.get("ssl").stringValue());
        assertEquals("false", smtp.get("starttls").stringValue());
        assertNotEquals("notifications@sanigest.local", smtp.get("from").stringValue(), "different senders");
    }

    @Test
    void mailpitHasNoRelayOrForwardingConfigured() throws Exception {
        JsonNode webui = get("/api/v1/webui");
        assertFalse(webui.get("MessageRelay").get("Enabled").asBoolean(), "Mailpit does not resend messages");
    }

    // ---------- helpers ----------

    NotificationMailProperties props(boolean enabled) {
        return new NotificationMailProperties(enabled, MailDeliveryMode.CAPTURE, "notifications@sanigest.local", "SaniGest",
            List.of("localhost", "127.0.0.1", "mailpit"));
    }

    SmtpEmailSender sender(JavaMailSenderImpl impl, NotificationMailProperties props) {
        var mail = new MailProperties();
        mail.setHost(impl.getHost());
        mail.setPort(impl.getPort());
        return new SmtpEmailSender(impl, props, mail, new EmailDeliveryMetrics(registry), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    static JavaMailSenderImpl mailpitSender() {
        return mailSender(MAILPIT.getHost(), MAILPIT.getMappedPort(1025));
    }

    /** Equivalent to what Spring Boot builds from config-data/notification-service.yml. */
    static JavaMailSenderImpl mailSender(String host, int port) {
        var impl = new JavaMailSenderImpl();
        impl.setHost(host);
        impl.setPort(port);
        impl.setProtocol("smtp");
        impl.setDefaultEncoding("UTF-8");
        var props = new Properties();
        props.setProperty("mail.smtp.auth", "false");
        props.setProperty("mail.smtp.starttls.enable", "false");
        props.setProperty("mail.smtp.connectiontimeout", "5000");
        props.setProperty("mail.smtp.timeout", "10000");
        props.setProperty("mail.smtp.writetimeout", "10000");
        props.setProperty("mail.debug", "false");
        impl.setJavaMailProperties(props);
        return impl;
    }

    ApplicationContextRunner bootRunner() {
        return new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class, MailSenderAutoConfiguration.class))
            .withUserConfiguration(MailConfiguration.class, ClockConfig.class, SmtpEmailSender.class, EmailDeliveryMetrics.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues(
                "spring.mail.protocol=smtp",
                "spring.mail.default-encoding=UTF-8",
                "spring.mail.properties.mail.smtp.auth=false",
                "spring.mail.properties.mail.smtp.connectiontimeout=5000",
                "spring.mail.properties.mail.smtp.timeout=10000",
                "spring.mail.properties.mail.smtp.writetimeout=10000",
                "notification.mail.enabled=true",
                "notification.mail.mode=CAPTURE",
                "notification.mail.from-address=notifications@sanigest.local",
                "notification.mail.from-name=SaniGest");
    }

    CompanyInvitationEmailRenderer renderer(ConsumedInvitations.Consumed consumed) {
        var repos = ConsumedInvitations.repositories(consumed.notification(), consumed.payload());
        var keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true,
            InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY_BASE64, ""));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock);
        var metrics = new RenderingMetrics(registry);
        var links = new InvitationLinkBuilder(new FrontendProperties("http://localhost:3000", "/invitations/accept"), metrics);
        var catalog = new NotificationTemplateCatalog();
        ClassLoader classLoader = getClass().getClassLoader();
        var engine = new NotificationTemplateEngine(catalog,
            NotificationTemplateConfiguration.engine(TemplateMode.HTML, "*.html", false, classLoader),
            NotificationTemplateConfiguration.engine(TemplateMode.TEXT, "*.txt", false, classLoader), classLoader,
            metrics);
        return new CompanyInvitationEmailRenderer(resolver, links, engine, catalog,
            new NotificationTemplateProperties("es-DO", "America/Santo_Domingo", false), metrics, clock);
    }

    static TemplateIdentifier template() {
        return new TemplateIdentifier("company-invitation", 1, Locale.forLanguageTag("es-DO"));
    }

    RenderedEmail syntheticEmail(String recipient) {
        return new RenderedEmail(UUID.randomUUID(), template(), recipient, "Prueba SaniGest " + runId,
            "<!DOCTYPE html>\n<html><body><p>Prueba " + runId + "</p></body></html>", "Prueba " + runId + "\n");
    }

    JsonNode awaitMessage(String messageId) throws Exception {
        String bare = messageId.substring(1, messageId.length() - 1);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            for (JsonNode message : get("/api/v1/messages?limit=500").get("messages")) {
                if (bare.equals(message.get("MessageID").stringValue())) {
                    return message;
                }
            }
            TimeUnit.MILLISECONDS.sleep(100);
        }
        return fail("Mailpit did not capture " + messageId);
    }

    int total() throws Exception {
        return get("/api/v1/messages?limit=1").get("total").asInt();
    }

    MimeMessage raw(String id) throws Exception {
        byte[] bytes = http.send(request("/api/v1/message/" + id + "/raw"), HttpResponse.BodyHandlers.ofByteArray()).body();
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(bytes));
    }

    JsonNode get(String path) throws Exception {
        var response = http.send(request(path), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), path);
        return JSON.readTree(response.body());
    }

    HttpRequest request(String path) {
        return HttpRequest.newBuilder(URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path))
            .GET().build();
    }

    static boolean isEmpty(JsonNode node) {
        return node == null || node.isNull() || node.isEmpty();
    }

    static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }
}
