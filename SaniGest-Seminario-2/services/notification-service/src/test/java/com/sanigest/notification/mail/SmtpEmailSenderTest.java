package com.sanigest.notification.mail;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.metrics.EmailDeliveryMetrics;
import com.sanigest.notification.utils.classifier.SmtpFailureClassifier;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Modifier;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.annotation.Transactional;

/**
 * §25: {@link SmtpEmailSender} with a mock {@link JavaMailSender} (without network). The MIME messages are built
 * with the real Jakarta Mail and serialized as {@code JavaMailSenderImpl} would, to inspect them. ONLY dummy data
 * (reserved domain example.com); the token is synthetic. Time with {@code Clock.fixed}.
 */
class SmtpEmailSenderTest {

    static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    static final String TOKEN = "SYNTHETIC-TOKEN-7f3a9c2e5b1d";
    static final String LINK = "https://app.sanigest.example/invitations/accept#invitationId="
        + "00000000-0000-4000-8000-000000000001&token=" + TOKEN;
    static final String RECIPIENT = "accountant@example.com";
    static final String SUBJECT = "Has sido invitado a Comercial del Caribe SRL en SaniGest";
    static final String HTML = "<!DOCTYPE html>\n<html lang=\"es\"><body><p>Únete a <b>Comercial del Caribe SRL</b></p>"
        + "<a href=\"" + LINK.replace("&", "&amp;") + "\">Aceptar invitación</a></body></html>";
    static final String TEXT = "Únete a Comercial del Caribe SRL\n\n" + LINK + "\n";
    static final Pattern MESSAGE_ID = Pattern.compile(
        "<[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}@sanigest\\.local>");

    final Session session = Session.getInstance(new Properties());
    JavaMailSender mailSender;
    MailProperties mailProperties;
    SimpleMeterRegistry registry;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(session));
        mailProperties = new MailProperties();
        mailProperties.setHost("mailpit");
        mailProperties.setPort(1025);
        registry = new SimpleMeterRegistry();
        logs = new ListAppender<>();
        logs.start();
        var logger = (Logger) LoggerFactory.getLogger(SmtpEmailSender.class);
        logger.setLevel(Level.DEBUG);
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        var logger = (Logger) LoggerFactory.getLogger(SmtpEmailSender.class);
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    // ---------- 1-10: sending and MIME construction ----------

    @Test
    void t01SuccessfulSendReturnsTheSmtpAcceptance() {
        RenderedEmail email = email();
        EmailDeliveryResult result = sender().send(email);

        assertTrue(MESSAGE_ID.matcher(result.messageId()).matches(), result.messageId());
        assertEquals(NOW, result.acceptedAt());
        assertEquals(MailDeliveryMode.CAPTURE, result.mode());
        verify(mailSender).createMimeMessage();
        verify(mailSender, times(1)).send(any(MimeMessage.class));
        assertEquals(1.0, registry.get("sanigest.notification.email.accepted").tag("mode", "CAPTURE").counter().count());
        assertEquals(1L, registry.get("sanigest.notification.email.duration").tag("result", "ACCEPTED").timer().count());
    }

    @Test
    void repliesGoToTheGivenAddressAndAnInvalidOneIsRejected() throws Exception {
        var plain = email();
        sender().send(withReplyTo(plain, "ana@cliente.example"));
        assertArrayEquals(new jakarta.mail.Address[] {new jakarta.mail.internet.InternetAddress("ana@cliente.example")},
            transmitted().getReplyTo());
        assertThrows(MailDeliveryException.class,
            () -> sender().send(withReplyTo(plain, "ana@cliente.example\r\nBcc: otro@example.com")));
    }

    private static RenderedEmail withReplyTo(RenderedEmail renderedEmail, String replyTo) {
        return new RenderedEmail(renderedEmail.notificationId(), renderedEmail.template(), renderedEmail.recipient(),
            renderedEmail.subject(), renderedEmail.htmlBody(), renderedEmail.textBody(),
            null, replyTo);
    }

    @Test
    void anInlineImageTravelsWithTheHtmlThatShowsIt() throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        var plain = email();
        sender().send(new RenderedEmail(plain.notificationId(), plain.template(), plain.recipient(), plain.subject(),
            plain.htmlBody(), plain.textBody(), new RenderedEmail.InlineImage("qr-dgii", png)));

        var alternative = (jakarta.mail.internet.MimeMultipart) transmitted().getContent();
        assertEquals(2, alternative.getCount());
        assertTrue(alternative.getBodyPart(0).isMimeType("text/plain"));
        assertTrue(alternative.getBodyPart(1).isMimeType("multipart/related"));
        var related = (jakarta.mail.internet.MimeMultipart) alternative.getBodyPart(1).getContent();
        assertTrue(related.getBodyPart(0).isMimeType("text/html"));
        var image = (jakarta.mail.internet.MimeBodyPart) related.getBodyPart(1);
        assertTrue(image.isMimeType("image/png"));
        assertEquals("<qr-dgii>", image.getContentID());
        assertArrayEquals(png, image.getInputStream().readAllBytes());
    }

    @Test
    void t02To10BuildsOneMultipartAlternativeMessageWithUtf8TextAndHtml() throws Exception {
        EmailDeliveryResult result = sender().send(email());
        MimeMessage sent = transmitted();

        // From only from configuration; a single To; without CC, BCC or Reply-To.
        var from = (InternetAddress) sent.getFrom()[0];
        assertEquals(1, sent.getFrom().length);
        assertEquals("notifications@sanigest.local", from.getAddress());
        assertEquals("SaniGest", from.getPersonal());
        assertArrayEquals(new InternetAddress[] {new InternetAddress(RECIPIENT)}, sent.getRecipients(Message.RecipientType.TO));
        assertNull(sent.getRecipients(Message.RecipientType.CC));
        assertNull(sent.getRecipients(Message.RecipientType.BCC));
        assertNull(sent.getHeader("Reply-To"));
        assertNull(sent.getHeader("Return-Path"));
        assertEquals(1, sent.getAllRecipients().length);

        assertEquals(SUBJECT, sent.getSubject());
        assertEquals(java.util.Date.from(NOW), sent.getSentDate());
        assertEquals(result.messageId(), sent.getMessageID(), "own Message-ID kept");
        assertEquals("1.0", sent.getHeader("MIME-Version")[0]);

        assertTrue(sent.getContentType().startsWith("multipart/alternative"), sent.getContentType());
        var multipart = (MimeMultipart) sent.getContent();
        assertEquals(2, multipart.getCount(), "a single message with both representations");
        var text = multipart.getBodyPart(0);
        var html = multipart.getBodyPart(1);
        assertTrue(text.isMimeType("text/plain"));
        assertTrue(html.isMimeType("text/html"));
        assertTrue(text.getContentType().toUpperCase(Locale.ROOT).contains("CHARSET=UTF-8"), text.getContentType());
        assertTrue(html.getContentType().toUpperCase(Locale.ROOT).contains("CHARSET=UTF-8"), html.getContentType());
        assertEquals(TEXT, normalize((String) text.getContent()), "text intact, link included");
        assertEquals(HTML, normalize((String) html.getContent()), "HTML intact, link unmodified");
        assertNull(sent.getHeader("Content-Disposition"), "no attachments");
    }

    @Test
    void t06Utf8SubjectAndSenderNameAreEncodedAndRoundTrip() throws Exception {
        String subject = "Invitación a Ñandú & Cía — 東京 € RD$";
        props = props(true, "SaniGest Notificación", List.of("mailpit"));
        sender().send(email(RECIPIENT, subject));
        MimeMessage sent = transmitted();
        assertEquals(subject, sent.getSubject());
        assertEquals("SaniGest Notificación", ((InternetAddress) sent.getFrom()[0]).getPersonal());
        String rawSubject = sent.getHeader("Subject")[0];
        assertTrue(rawSubject.startsWith("=?UTF-8?"), "RFC 2047 encoded: " + rawSubject);
        assertTrue(rawSubject.chars().allMatch(character -> character < 0x80), "ASCII-only header");
    }

    @Test
    void t10MessageIdIsUniquePerSendAndCarriesNoBusinessData() {
        var firstEmailDeliveryResult = sender().send(email());
        var secondEmailDeliveryResult = sender().send(email());
        assertNotEquals(firstEmailDeliveryResult.messageId(), secondEmailDeliveryResult.messageId());
        for (var emailDeliveryResult : List.of(firstEmailDeliveryResult, secondEmailDeliveryResult)) {
            assertTrue(MESSAGE_ID.matcher(emailDeliveryResult.messageId()).matches());
            assertFalse(emailDeliveryResult.messageId().contains("accountant") || emailDeliveryResult.messageId()
                .contains(TOKEN));
        }
    }

    // ---------- 11-16: validation ----------

    @Test
    void t11To13RejectsInvalidListsAndInjectedRecipientsBeforeBuildingAnything() {
        List<String> invalid = List.of(
            "no-es-un-correo", "accountant@", "@example.com", "accountant@example",
            "admin@example.com,cashier@example.com", "admin@example.com;cashier@example.com",
            "admin@example.com, cashier@example.com", "admin@example.com\r\nBcc: spy@example.com",
            "admin@example.com\nBcc: spy@example.com", "admin@example.com\r", "admin@example.com\u0000",
            "admin@example.com ", "Admin <admin@example.com>", "\"admin\"@example.com", "admin(x)@example.com",
            "group: admin@example.com;", "Admin@Example.com", " admin@example.com", "admin@example.com ",
            "ad min@example.com", "admin@ex@ample.com", "ñandú@example.com", "admin@exämple.com",
            "a".repeat(250) + "@example.com");
        for (String recipient : invalid) {
            assertFailure(MailDeliveryFailure.INVALID_RECIPIENT, () -> sender().send(email(recipient, SUBJECT)), recipient);
        }
        verifyNoInteractions(mailSender);
    }

    @Test
    void t14To15RejectsUnsafeOrEmptySubjects() {
        List<String> invalid = List.of("Hola\r\nBcc: spy@example.com", "Hola\nX-Injected: 1", "Hola\rX", "Tab\taquí",
            "Nulo\u0000", "Sep ", "‮evil", "x".repeat(201));
        for (String subject : invalid) {
            assertFailure(MailDeliveryFailure.INVALID_SUBJECT, () -> sender().send(email(RECIPIENT, subject)), subject);
        }
        // Empty or blank does not even get to build a RenderedEmail.
        assertThrows(IllegalArgumentException.class, () -> email(RECIPIENT, " "));
        assertFailure(MailDeliveryFailure.INVALID_SUBJECT, () -> SmtpEmailSender.encodeSubject(" "), "blanco");
        assertFailure(MailDeliveryFailure.INVALID_SUBJECT, () -> SmtpEmailSender.encodeSubject(null), "null");
        verifyNoInteractions(mailSender);
    }

    @Test
    void t16RejectsInvalidContent() {
        String big = "x".repeat(SmtpEmailSender.MAX_BODY_LENGTH + 1);
        List<String[]> invalid = List.of(
            new String[] {"<p>sin documento</p>", TEXT},
            new String[] {"texto plano como HTML", TEXT},
            new String[] {"<html><body>nulo\u0000</body></html>", TEXT},
            new String[] {HTML, "texto\u0000"},
            new String[] {"<html><body>" + big + "</body></html>", TEXT},
            new String[] {HTML, big});
        for (String[] invalidCase : invalid) {
            assertFailure(MailDeliveryFailure.INVALID_EMAIL_CONTENT,
                () -> sender().send(new RenderedEmail(UUID.randomUUID(), template(), RECIPIENT, SUBJECT, invalidCase[0],
                    invalidCase[1])), "contenido");
        }
        verifyNoInteractions(mailSender);
        assertEquals(6.0, registry.get("sanigest.notification.email.failure")
            .tag("errorCategory", "INVALID_EMAIL_CONTENT").tag("disposition", "PERMANENT").counter().count());
    }

    @Test
    void t16AcceptsCommentsBeforeTheHtmlTagAndRejectsAnUnclosedOne() {
        for (String start : List.of("<html>", " \n<!doctype HTML>\n<!-- a\n - b --> <!----><HTML lang=\"es\">", "<!-- <html> --><html>")) {
            assertDoesNotThrow(() -> SmtpEmailSender.requireContent(start + "</html>", TEXT), start);
        }
        String many = "<!-- a -->".repeat(20_000);
        assertDoesNotThrow(() -> SmtpEmailSender.requireContent(many + "<html></html>", TEXT));
        for (String start : List.of("<!-- <html>", many + "<!-- <html>", "<!-- a --> texto <html>", "<htmlx>")) {
            assertFailure(MailDeliveryFailure.INVALID_EMAIL_CONTENT, () -> SmtpEmailSender.requireContent(start, TEXT), "contenido");
        }
    }

    // ---------- 17-18: configuration ----------

    @Test
    void t17DisabledSendingOpensNothing() {
        props = props(false, "SaniGest", List.of("mailpit"));
        var exception = assertFailure(MailDeliveryFailure.MAIL_DISABLED, () -> sender().send(email()), "deshabilitado");
        assertEquals(MailDeliveryFailure.Disposition.CONFIGURATION, exception.disposition());
        assertFalse(exception.retryable());
        verifyNoInteractions(mailSender);
    }

    @Test
    void t18RejectsExternalSmtpTargetsBeforeConnecting() {
        for (String host : List.of("smtp.gmail.com", "smtp.office365.com", "email-smtp.us-east-1.amazonaws.com",
                                   "smtp.sendgrid.net", "smtp.mailgun.org", "smtp.resend.com", "8.8.8.8")) {
            mailProperties.setHost(host);
            assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender().send(email()), host);
        }
        mailProperties.setHost("mailpit");
        mailProperties.setUsername("apikey");
        assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender().send(email()), "credenciales");
        mailProperties.setUsername(null);
        props = props(true, "SaniGest", List.of("mailpit", "smtp.gmail.com"));
        assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender().send(email()), "lista ampliada");
        verifyNoInteractions(mailSender);
        assertTrue(logs.list.stream().noneMatch(loggedEvent -> loggedEvent.getFormattedMessage().contains("gmail")
            || loggedEvent.getFormattedMessage().contains("apikey")), "the log names the property, not the value");
    }

    @Test
    void t18TheEffectiveSenderIsCheckedNotOnlyTheProperties() {
        var impl = spy(new JavaMailSenderImpl());
        impl.setHost("smtp.example.com");
        impl.setPort(25);
        var sender = new SmtpEmailSender(impl, props, mailProperties, new EmailDeliveryMetrics(registry), clock());
        assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender.send(email()), "emisor efectivo");

        impl.setHost("mailpit");
        impl.setUsername("user");
        impl.setPassword("pass");
        assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender.send(email()),
            "credenciales del emisor");

        impl.setUsername(null);
        impl.setPassword(null);
        var javaMail = new Properties();
        javaMail.setProperty("mail.smtp.starttls.enable", "true");
        impl.setJavaMailProperties(javaMail);
        assertFailure(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION, () -> sender.send(email()), "TLS");
        verify(impl, never()).createMimeMessage();
        verify(impl, never()).send(any(MimeMessage.class));
    }

    // ---------- 19-24: errors ----------

    @Test
    void t19PreparationFailuresAreNotSent() {
        when(mailSender.createMimeMessage()).thenThrow(new MailPreparationException("sin sesión"));
        var exception = assertFailure(MailDeliveryFailure.MAIL_PREPARATION_FAILED, () -> sender().send(email()),
            "preparación");
        assertEquals(MailDeliveryFailure.Disposition.PERMANENT, exception.disposition());
        verify(mailSender, never()).send(any(MimeMessage.class));
        reset(mailSender);
        doThrow(new MailPreparationException("x")).when(mailSender).send(any(MimeMessage.class));
        when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(session));
        assertFailure(MailDeliveryFailure.MAIL_PREPARATION_FAILED, () -> sender().send(email()), "preparación en send");
    }

    @Test
    void t20ConnectionFailureIsTransientAndCounted() {
        failWith(message -> connectFailure(message, new MessagingException("Couldn't connect to host",
            new ConnectException("Connection refused"))));
        var exception = assertFailure(MailDeliveryFailure.MAIL_CONNECTION_FAILED, () -> sender().send(email()),
            "conexión");
        assertTrue(exception.retryable());
        assertEquals("ConnectException", exception.causeType());
        assertEquals(1.0, registry.get("sanigest.notification.email.connection.failure")
            .tag("errorCategory", "MAIL_CONNECTION_FAILED").counter().count());
    }

    @Test
    void t21ConnectionTimeoutIsTransient() {
        failWith(message -> connectFailure(message, new MessagingException("Exception reading response",
            new SocketTimeoutException("Read timed out"))));
        var exception = assertFailure(MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT, () -> sender().send(email()),
            "timeout");
        assertTrue(exception.retryable());
        assertEquals("SocketTimeoutException", exception.causeType());
    }

    @Test
    void t22TemporaryRejection4xxIsRetryable() throws Exception {
        var rcpt = new SMTPAddressFailedException(new InternetAddress(RECIPIENT), "RCPT TO", 451, "451 4.3.0 Try later");
        failWith(message -> new MailSendException(Map.of(message, new SendFailedException("Invalid Addresses", rcpt))));
        var exception = assertFailure(MailDeliveryFailure.MAIL_TEMPORARY_REJECTION, () -> sender().send(email()),
            "4xx");
        assertTrue(exception.retryable());
        assertEquals(451, exception.smtpReplyCode().getAsInt());
        assertFalse(exception.getMessage().contains(RECIPIENT), "the SMTP response quotes the email; it is not copied");
    }

    @Test
    void t23PermanentRejection5xxIsNotRetryable() throws Exception {
        var data = new SMTPSendFailedException("DATA", 554, "554 5.7.1 Rejected", null, null, null, null);
        failWith(message -> new MailSendException(Map.of(message, data)));
        var exception = assertFailure(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, () -> sender().send(email()),
            "5xx");
        assertFalse(exception.retryable());
        assertEquals(554, exception.smtpReplyCode().getAsInt());

        var rcpt = new SMTPAddressFailedException(new InternetAddress(RECIPIENT), "RCPT TO", 550, "550 5.1.1 Unknown");
        failWith(message -> new MailSendException(Map.of(message, new SendFailedException("Invalid Addresses", rcpt))));
        assertEquals(550, assertFailure(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, () -> sender().send(email()), "550")
            .smtpReplyCode().getAsInt());

        failWith(message -> new MailSendException(Map.of(message, new SendFailedException("Invalid Addresses"))));
        assertFailure(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, () -> sender().send(email()), "sin código");
    }

    @Test
    void t24AmbiguousOutcomesAreUnknownAndNeverReportedAsAccepted() {
        // Timeout reading the final response after DATA: the server may have accepted the message.
        failWith(message -> new MailSendException(Map.of(message, new MessagingException("Exception reading response",
            new SocketTimeoutException("Read timed out")))));
        var exception = assertFailure(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, () -> sender().send(email()),
            "timeout tras DATA");
        assertEquals(MailDeliveryFailure.Disposition.UNKNOWN, exception.disposition());
        assertFalse(exception.retryable(), "retrying may duplicate the email: the worker decides");

        // Close (QUIT) failed after sending.
        failWith(mimeMessage -> new MailSendException("Failed to close server connection after message sending",
            new MessagingException("closed")));
        assertFailure(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, () -> sender().send(email()), "cierre");

        // Unexpected exception from the sender.
        failWith(message -> new IllegalStateException("unexpected"));
        assertFailure(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, () -> sender().send(email()), "inesperado");

        assertEquals(3.0, registry.get("sanigest.notification.email.delivery.unknown").counter().count());
        assertThrows(Exception.class, () -> registry.get("sanigest.notification.email.accepted").counter());
    }

    @Test
    void authenticationFailureIsAConfigurationProblem() {
        failWith(message -> new MailAuthenticationException("bad credentials"));
        var exception = assertFailure(MailDeliveryFailure.MAIL_AUTHENTICATION_FAILED, () -> sender().send(email()),
            "auth");
        assertEquals(MailDeliveryFailure.Disposition.CONFIGURATION, exception.disposition());
    }

    // ---------- 25-28: security and limits ----------

    @Test
    void t25NoSecretsInLogsExceptionsResultsOrMetrics() throws Exception {
        var emailDeliveryResult = sender().send(email());
        var rejected = new SMTPAddressFailedException(new InternetAddress(RECIPIENT), "RCPT TO", 550,
            "550 " + RECIPIENT + " " + TOKEN);
        failWith(message -> new MailSendException(Map.of(message,
            new SendFailedException("Invalid Addresses", rejected))));
        var exception = assertThrows(MailDeliveryException.class, () -> sender().send(email()));
        var invalid = assertThrows(MailDeliveryException.class,
            () -> sender().send(email(RECIPIENT, "Hola\r\nBcc: " + TOKEN)));

        assertFalse(logs.list.isEmpty());
        for (String secret : List.of(TOKEN, RECIPIENT, "accountant", SUBJECT, "Comercial del Caribe", "invitations/accept",
                                     "<html", "Únete")) {
            for (var event : logs.list) {
                assertFalse(event.getFormattedMessage().contains(secret), secret + " in log: " + event.getFormattedMessage());
                assertNull(event.getThrowableProxy(), "no traces with Jakarta Mail messages");
            }
            for (var mailDeliveryException : List.of(exception, invalid)) {
                assertFalse(String.valueOf(mailDeliveryException.getMessage()).contains(secret), secret);
                assertNull(mailDeliveryException.getCause(),
                    "the cause (with addresses and SMTP responses) is not chained");
            }
            assertFalse(emailDeliveryResult.toString().contains(secret));
            registry.getMeters().forEach(meter -> meter.getId().getTags().forEach(tag ->
                assertFalse(tag.getValue().contains(secret), "tag " + tag)));
        }
        Set<String> tagKeys = new java.util.HashSet<>();
        registry.getMeters().stream().filter(meter -> meter.getId().getName().startsWith("sanigest.notification.email"))
            .forEach(meter -> meter.getId().getTags().forEach(tag -> tagKeys.add(tag.getKey())));
        assertTrue(Set.of("mode", "errorCategory", "disposition", "result").containsAll(tagKeys), tagKeys.toString());
    }

    @Test
    void t26NoPersistenceTransactionsOrUnrelatedDependencies() {
        var ctor = SmtpEmailSender.class.getConstructors();
        assertEquals(1, ctor.length);
        assertEquals(List.of(JavaMailSender.class, NotificationMailProperties.class, MailProperties.class,
            EmailDeliveryMetrics.class, Clock.class), Arrays.asList(ctor[0].getParameterTypes()));
        for (var type : List.of(SmtpEmailSender.class, EmailSender.class, SmtpFailureClassifier.class)) {
            assertNull(type.getAnnotation(Transactional.class));
            assertNull(type.getAnnotation(jakarta.transaction.Transactional.class));
            for (var method : type.getDeclaredMethods()) {
                assertNull(method.getAnnotation(Transactional.class), method.toString());
                assertNull(method.getAnnotation(jakarta.transaction.Transactional.class), method.toString());
            }
            for (var field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                String name = field.getType().getName();
                assertFalse(name.contains(".repository.") || name.contains(".entity.") || name.startsWith("jakarta.persistence")
                    || name.startsWith("javax.sql") || name.contains("jdbc") || name.contains("kafka")
                    || name.contains("keycloak") || name.contains("grpc"), field.toString());
            }
        }
    }

    @Test
    void t27NoAutomaticRetries() {
        failWith(message -> connectFailure(message, new MessagingException("x", new ConnectException("refused"))));
        assertThrows(MailDeliveryException.class, () -> sender().send(email()));
        verify(mailSender, times(1)).createMimeMessage();
        verify(mailSender, times(1)).send(any(MimeMessage.class));
        verifyNoMoreInteractions(mailSender);
    }

    @Test
    void t28TheRenderedEmailIsNotModified() {
        RenderedEmail email = email();
        var before = List.of(email.notificationId(), email.template(), email.recipient(), email.subject(),
            email.htmlBody(), email.textBody());
        sender().send(email);
        failWith(message -> new IllegalStateException("x"));
        assertThrows(MailDeliveryException.class, () -> sender().send(email));
        assertEquals(before, List.of(email.notificationId(), email.template(), email.recipient(), email.subject(),
            email.htmlBody(), email.textBody()));
    }

    // ---------- helpers ----------

    NotificationMailProperties props = props(true, "SaniGest", List.of("localhost", "127.0.0.1", "mailpit"));

    static NotificationMailProperties props(boolean enabled, String fromName, List<String> allowed) {
        return new NotificationMailProperties(enabled, MailDeliveryMode.CAPTURE, "notifications@sanigest.local", fromName,
            allowed);
    }

    SmtpEmailSender sender() {
        return new SmtpEmailSender(mailSender, props, mailProperties, new EmailDeliveryMetrics(registry), clock());
    }

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    static TemplateIdentifier template() {
        return new TemplateIdentifier("company-invitation", 1, Locale.forLanguageTag("es-DO"));
    }

    static RenderedEmail email() {
        return email(RECIPIENT, SUBJECT);
    }

    static RenderedEmail email(String recipient, String subject) {
        return new RenderedEmail(UUID.randomUUID(), template(), recipient, subject, HTML, TEXT);
    }

    /** The message handed to the sender, after {@code saveChanges} as {@code JavaMailSenderImpl} does, serialized and read again. */
    MimeMessage transmitted() throws Exception {
        var captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, atLeastOnce()).send(captor.capture());
        MimeMessage message = captor.getValue();
        String id = message.getMessageID();
        message.saveChanges();
        message.setHeader("Message-ID", id);
        var out = new ByteArrayOutputStream();
        message.writeTo(out);
        return new MimeMessage(session, new ByteArrayInputStream(out.toByteArray()));
    }

    void failWith(java.util.function.Function<MimeMessage, RuntimeException> failure) {
        doAnswer(invocation -> { throw failure.apply(invocation.getArgument(0)); }).when(mailSender)
            .send(any(MimeMessage.class));
    }

    /** Form of {@code JavaMailSenderImpl} when the connection fails: same cause for all the messages. */
    static MailSendException connectFailure(MimeMessage message, Exception cause) {
        return new MailSendException("Mail server connection failed", cause, Map.of(message, cause));
    }

    static String normalize(String text) {
        return text.replace("\r\n", "\n");
    }

    static MailDeliveryException assertFailure(MailDeliveryFailure expected, org.junit.jupiter.api.function.Executable call,
                                               String label) {
        var exception = assertThrows(MailDeliveryException.class, call, label);
        assertEquals(expected, exception.failure(), label);
        return exception;
    }

}
