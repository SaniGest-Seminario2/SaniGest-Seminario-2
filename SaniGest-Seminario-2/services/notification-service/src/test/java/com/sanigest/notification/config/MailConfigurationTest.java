package com.sanigest.notification.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.mail.javamail.JavaMailSender;
import com.sanigest.notification.enums.MailDeliveryMode;

/** Validation of the SMTP configuration and the sender on startup. Without network. */
class MailConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class, MailSenderAutoConfiguration.class))
        .withUserConfiguration(MailConfiguration.class)
        .withPropertyValues(
            "spring.mail.host=mailpit",
            "spring.mail.port=1025",
            "spring.mail.properties.mail.smtp.connectiontimeout=5000",
            "spring.mail.properties.mail.smtp.timeout=10000",
            "spring.mail.properties.mail.smtp.writetimeout=10000",
            "notification.mail.from-address=no-reply@sanigest.local",
            "notification.mail.from-name=SaniGest");

    @Test
    void validConfigurationLoads() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).hasSingleBean(JavaMailSender.class);
            var props = ctx.getBean(NotificationMailProperties.class);
            assertThat(props.fromAddress()).isEqualTo("no-reply@sanigest.local");
            assertThat(props.fromName()).isEqualTo("SaniGest");
        });
    }

    @Test
    void rejectsInvalidSender() {
        runner.withPropertyValues("notification.mail.from-address=no-es-un-correo")
            .run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues("notification.mail.from-address=")
            .run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues("notification.mail.from-name=")
            .run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues("notification.mail.from-name=SaniGest\r\nBcc: x@example.com")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void rejectsMissingOrNonPositiveTimeouts() {
        runner.withPropertyValues("spring.mail.properties.mail.smtp.timeout=0")
            .run(ctx -> assertThat(ctx).getFailure().rootCause()
                .hasMessage("spring.mail.properties.mail.smtp.timeout debe ser un número positivo de milisegundos"));
        runner.withPropertyValues("spring.mail.properties.mail.smtp.writetimeout=abc")
            .run(ctx -> assertThat(ctx).hasFailed());
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class, MailSenderAutoConfiguration.class))
            .withUserConfiguration(MailConfiguration.class)
            .withPropertyValues("spring.mail.host=mailpit", "spring.mail.port=1025",
                "notification.mail.from-address=no-reply@sanigest.local", "notification.mail.from-name=SaniGest")
            .run(ctx -> assertThat(ctx).getFailure().rootCause().hasMessageContaining("mail.smtp.connectiontimeout"));
    }

    @Test
    void captureModeDefaultsAreSafe() {
        runner.run(ctx -> {
            var props = ctx.getBean(NotificationMailProperties.class);
            assertThat(props.enabled()).isFalse();
            assertThat(props.mode()).isEqualTo(MailDeliveryMode.CAPTURE);
            assertThat(props.allowedSmtpHosts()).containsExactly("localhost", "127.0.0.1", "mailpit");
        });
        runner.withPropertyValues("spring.mail.host=localhost").run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues("spring.mail.host=127.0.0.1").run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues("spring.mail.host=MAILPIT").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void tc06RejectsExternalSmtpHostsBeforeAnyConnection() {
        for (String host : new String[] {"smtp.gmail.com", "smtp.office365.com", "email-smtp.us-east-1.amazonaws.com",
                                         "smtp.sendgrid.net", "smtp.example.com", "8.8.8.8", "mailpit.evil.example"}) {
            runner.withPropertyValues("spring.mail.host=" + host).run(ctx -> assertThat(ctx).getFailure().rootCause()
                .hasMessage("spring.mail.host no está autorizado en modo CAPTURE (notification.mail.allowed-smtp-hosts)")
                .hasMessageNotContaining(host));
        }
    }

    @Test
    void rejectsAllowListsThatIncludeNonLocalHosts() {
        for (String allowed : new String[] {"smtp.gmail.com", "8.8.8.8", "2130706433", "mailpit.example.com", "10.0.0.5"}) {
            runner.withPropertyValues("notification.mail.allowed-smtp-hosts=mailpit," + allowed)
                .run(ctx -> assertThat(ctx).getFailure().rootCause()
                    .hasMessageContaining("notification.mail.allowed-smtp-hosts solo admite destinos locales"));
        }
        runner.withPropertyValues("notification.mail.allowed-smtp-hosts=")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void rejectsCredentialsTlsProxyOtherProtocolsAndJndi() {
        String[][] cases = {
            {"spring.mail.username=apikey"},
            {"spring.mail.password=secret-value"},
            {"spring.mail.protocol=smtps"},
            {"spring.mail.properties.mail.smtp.auth=true"},
            {"spring.mail.properties.mail.smtp.starttls.enable=true"},
            {"spring.mail.properties.mail.smtp.starttls.required=true"},
            {"spring.mail.properties.mail.smtp.ssl.enable=true"},
            {"spring.mail.properties.mail.smtp.proxy.host=proxy.example.com"},
            {"spring.mail.properties.mail.smtp.socks.host=socks.example.com"},
        };
        for (String[] c : cases) {
            runner.withPropertyValues(c).run(ctx -> assertThat(ctx).getFailure().rootCause()
                .hasMessageContaining("modo CAPTURE")
                .hasMessageNotContaining("secret-value")
                .hasMessageNotContaining("apikey"));
        }
        // With JNDI the container would decide the session (and its target): it never starts in CAPTURE.
        runner.withPropertyValues("spring.mail.jndi-name=java:comp/env/mail/Session").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void rejectsUnknownModesAndRealSenderDomains() {
        runner.withPropertyValues("notification.mail.mode=REAL").run(ctx -> assertThat(ctx).hasFailed());
        // Empty = safe default value (CAPTURE), never a different mode.
        runner.withPropertyValues("notification.mail.mode=").run(ctx ->
            assertThat(ctx.getBean(NotificationMailProperties.class).mode()).isEqualTo(MailDeliveryMode.CAPTURE));
        runner.withPropertyValues("notification.mail.from-address=notifications@gmail.com")
            .run(ctx -> assertThat(ctx).getFailure().rootCause()
                .hasMessageContaining("notification.mail.from-address debe usar un dominio local o reservado"));
        runner.withPropertyValues("notification.mail.from-address=notifications@example.com")
            .run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues("notification.mail.from-address=notifications@mail.sanigest.test")
            .run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues("notification.mail.from-address=notificación@sanigest.local")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void externalConfigurationIsRejectedEvenWithSendingDisabled() {
        runner.withPropertyValues("notification.mail.enabled=false", "spring.mail.host=smtp.gmail.com")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void rejectsMissingHostOrInvalidPort() {
        runner.withPropertyValues("spring.mail.host=")
            .run(ctx -> assertThat(ctx).getFailure().rootCause().hasMessage("spring.mail.host es obligatorio"));
        runner.withPropertyValues("spring.mail.port=0")
            .run(ctx -> assertThat(ctx).getFailure().rootCause().hasMessageContaining("spring.mail.port"));
    }
}
