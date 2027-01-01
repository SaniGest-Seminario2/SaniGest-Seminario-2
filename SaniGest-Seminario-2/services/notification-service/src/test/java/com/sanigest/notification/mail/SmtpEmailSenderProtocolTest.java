package com.sanigest.notification.mail;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.mail.ScriptedSmtpServer.Script;
import com.sanigest.notification.metrics.EmailDeliveryMetrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.mail.internet.MimeMessage;

import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Classification with the real SMTP protocol ({@link JavaMailSenderImpl} + Angus Mail) against
 * {@link ScriptedSmtpServer} on loopback: it verifies the real form of the exceptions in each phase
 * (connection, RCPT, end of DATA, lost response). Short, finite timeouts. Without Docker or an external
 * network.
 */
class SmtpEmailSenderProtocolTest {

    @Test
    void acceptedMessageCarriesOneRecipientAndTheGeneratedMessageId() throws Exception {
        try (var server = new ScriptedSmtpServer(Script.ACCEPT)) {
            var impl = spy(mailSender(server.port()));
            EmailDeliveryResult result = sender(impl).send(SmtpEmailSenderTest.email());

            assertEquals(List.of("<accountant@example.com>"), server.recipients, "a single RCPT TO, without CC or BCC");
            String data = server.messages.getFirst();
            assertTrue(data.contains("Message-ID: " + result.messageId() + "\n"), "own Message-ID on the wire");
            assertTrue(data.contains("Content-Type: multipart/alternative"));
            assertFalse(data.toLowerCase().contains("\nbcc:"));
            verify(impl, times(1)).send(any(MimeMessage.class));
        }
    }

    @Test
    void refusedConnectionIsConnectionFailed() throws Exception {
        var exception = failure(mailSender(ScriptedSmtpServer.closedPort()));
        assertEquals(MailDeliveryFailure.MAIL_CONNECTION_FAILED, exception.failure());
        assertTrue(exception.retryable());
    }

    @Test
    void silentGreetingIsConnectionTimeout() throws Exception {
        try (var server = new ScriptedSmtpServer(Script.SILENT_GREETING)) {
            var exception = failure(mailSender(server.port()));
            assertEquals(MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT, exception.failure());
            assertEquals("SocketTimeoutException", exception.causeType());
            assertTrue(server.messages.isEmpty());
        }
    }

    @Test
    void rcpt451IsTemporaryAnd550IsPermanent() throws Exception {
        try (var server = new ScriptedSmtpServer(Script.REJECT_RCPT_451)) {
            var exception = failure(mailSender(server.port()));
            assertEquals(MailDeliveryFailure.MAIL_TEMPORARY_REJECTION, exception.failure());
            assertEquals(451, exception.smtpReplyCode().getAsInt());
            assertTrue(server.messages.isEmpty(), "it did not reach DATA");
        }
        try (var server = new ScriptedSmtpServer(Script.REJECT_RCPT_550)) {
            var exception = failure(mailSender(server.port()));
            assertEquals(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, exception.failure());
            assertEquals(550, exception.smtpReplyCode().getAsInt());
        }
    }

    @Test
    void endOfData452IsTemporaryAnd554IsPermanent() throws Exception {
        try (var server = new ScriptedSmtpServer(Script.REJECT_DATA_452)) {
            var exception = failure(mailSender(server.port()));
            assertEquals(MailDeliveryFailure.MAIL_TEMPORARY_REJECTION, exception.failure());
            assertEquals(452, exception.smtpReplyCode().getAsInt());
        }
        try (var server = new ScriptedSmtpServer(Script.REJECT_DATA_554)) {
            var exception = failure(mailSender(server.port()));
            assertEquals(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, exception.failure());
            assertEquals(554, exception.smtpReplyCode().getAsInt());
        }
    }

    @Test
    void lostResponseAfterDataIsUnknownBecauseTheServerMayHaveAcceptedIt() throws Exception {
        try (var server = new ScriptedSmtpServer(Script.HANG_AFTER_DATA)) {
            var impl = spy(mailSender(server.port()));
            var exception = failure(impl);
            assertEquals(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, exception.failure());
            assertEquals(MailDeliveryFailure.Disposition.UNKNOWN, exception.disposition());
            assertEquals(1, server.messages.size(), "the server received the whole message");
            assertEquals(1, server.connections.get(), "no automatic retries");
            verify(impl, times(1)).send(any(MimeMessage.class));
        }
    }

    // ---------- helpers ----------

    static JavaMailSenderImpl mailSender(int port) {
        var impl = new JavaMailSenderImpl();
        impl.setHost("127.0.0.1");
        impl.setPort(port);
        impl.setProtocol("smtp");
        impl.setDefaultEncoding("UTF-8");
        var props = new Properties();
        props.setProperty("mail.smtp.auth", "false");
        props.setProperty("mail.smtp.connectiontimeout", "2000");
        props.setProperty("mail.smtp.timeout", "1000");
        props.setProperty("mail.smtp.writetimeout", "1000");
        impl.setJavaMailProperties(props);
        return impl;
    }

    static SmtpEmailSender sender(JavaMailSenderImpl impl) {
        var mail = new MailProperties();
        mail.setHost("127.0.0.1");
        return new SmtpEmailSender(impl, SmtpEmailSenderTest.props(true, "SaniGest", List.of("127.0.0.1")), mail,
            new EmailDeliveryMetrics(new SimpleMeterRegistry()), SmtpEmailSenderTest.clock());
    }

    static MailDeliveryException failure(JavaMailSenderImpl impl) {
        return assertThrows(MailDeliveryException.class, () -> sender(impl).send(SmtpEmailSenderTest.email()));
    }
}
