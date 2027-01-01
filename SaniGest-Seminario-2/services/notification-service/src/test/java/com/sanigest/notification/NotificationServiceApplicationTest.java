package com.sanigest.notification;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.mail.EmailSender;
import com.sanigest.notification.mail.SmtpEmailSender;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.repository.NotificationRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;

import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.ClassUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full startup of the service with a real PostgreSQL, without Config Server (test profile in
 * src/test/resources/application.yml). SMTP points to a local port that is not used: the test verifies
 * that nothing is sent.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationServiceApplicationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @LocalServerPort private int port;
    @Autowired private ApplicationContext context;
    @Autowired private NotificationRepository repository;
    @Autowired private NotificationMailProperties mailProperties;
    @Autowired private MailProperties springMail;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private JavaMailSender mailSender;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void contextStartsWithRepositoriesAndDatabase() {
        assertNotNull(repository);
        assertEquals(0, repository.count());
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM pg_indexes WHERE indexname = 'uk_notifications_source_delivery'", Integer.class),
            "the migrations ran on startup");
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM pg_indexes WHERE indexname = 'uk_inbox_events_consumer_event'", Integer.class),
            "the migrations ran on startup");
    }

    @Test
    void mailConfigurationIsLoadedWithoutSendingAnything() {
        assertEquals("notifications@sanigest.local", mailProperties.fromAddress());
        assertEquals("SaniGest", mailProperties.fromName());
        assertFalse(mailProperties.enabled(), "sending disabled by default");
        assertEquals(MailDeliveryMode.CAPTURE, mailProperties.mode());
        assertInstanceOf(SmtpEmailSender.class, context.getBean(EmailSender.class));
        assertEquals("localhost", springMail.getHost());
        assertEquals(1025, springMail.getPort());
        assertEquals("5000", springMail.getProperties().get("mail.smtp.connectiontimeout"));

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(mailSender, never()).send(any(SimpleMailMessage[].class));
        verify(mailSender, never()).send(any(MimeMessage.class));
        verify(mailSender, never()).send(any(MimeMessage[].class));
    }

    @Test
    void disabledConsumerCreatesNoKafkaBeansAndNoScheduling() {
        // notification.kafka.consumer.enabled=false in the test profile.
        assertEquals(0, context.getBeanNamesForType(CompanyInvitationKafkaConsumer.class).length);
        assertEquals(0, context.getBeanNamesForType(MessagingService.class).length);
        assertFalse(ClassUtils.isPresent("org.springframework.kafka.annotation.KafkaListener", null),
            "without spring-kafka: consumption goes through kafka-messaging");
        assertFalse(Arrays.stream(context.getBeanDefinitionNames()).anyMatch(beanName ->
            beanName.equals("org.springframework.context.annotation.internalScheduledAnnotationProcessor")),
            "without @EnableScheduling");
    }

    @Test
    void healthEndpointsAreAvailable() throws Exception {
        var health = get("/actuator/health");
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"UP\""), health.body());
        assertFalse(health.body().contains("components"), "no details: show-details=never");

        assertEquals(200, get("/actuator/health/liveness").statusCode());
        var readiness = get("/actuator/health/readiness");
        assertEquals(200, readiness.statusCode());
        assertTrue(readiness.body().contains("\"status\":\"UP\""));
        assertEquals(200, get("/actuator/info").statusCode());
    }

    @Test
    void sensitiveActuatorEndpointsAndOtherPathsAreNotAvailable() throws Exception {
        for (String path : new String[] {"/actuator/env", "/actuator/configprops", "/actuator/heapdump",
                                         "/actuator/beans", "/actuator", "/notifications", "/"}) {
            int status = get(path).statusCode();
            assertTrue(status == 403 || status == 404, path + " -> " + status);
        }
        var post = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
            .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, post.statusCode());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }
}
