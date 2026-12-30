package com.sanigest.notification.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.notification.metrics.EmailDeliveryMetrics;
import com.sanigest.notification.service.NotificationClaimService;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.messaging.NotificationDeliveryScheduler;
import com.sanigest.notification.service.NotificationDeliveryStateService;
import com.sanigest.notification.service.NotificationDeliveryWorker;
import com.sanigest.notification.messaging.NotificationPayloadCleanupScheduler;
import com.sanigest.notification.service.NotificationPayloadCleanupService;
import com.sanigest.notification.policy.NotificationRetryPolicy;
import com.sanigest.notification.mail.SmtpEmailSender;
import com.sanigest.notification.service.NotificationDeliveryDataLoader;
import com.sanigest.notification.templates.NotificationRendererRegistry;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

/**
 * Activation of the Delivery Worker and validation of {@code notification.delivery.*} (§8, §19, TC-07, TC-08). Minimal
 * context without PostgreSQL or SMTP: the collaborators with a database are mocks.
 */
class NotificationDeliveryConfigurationTest {

    final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class, MailSenderAutoConfiguration.class))
        .withUserConfiguration(MailConfiguration.class, NotificationDeliveryConfiguration.class, ClockConfig.class,
            SmtpEmailSender.class, EmailDeliveryMetrics.class, NotificationDeliveryMetrics.class,
            NotificationRetryPolicy.class, NotificationDeliveryWorker.class, NotificationDeliveryScheduler.class,
            NotificationPayloadCleanupScheduler.class)
        .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
        .withBean(NotificationClaimService.class, () -> mock(NotificationClaimService.class))
        .withBean(NotificationDeliveryStateService.class, () -> mock(NotificationDeliveryStateService.class))
        .withBean(NotificationDeliveryDataLoader.class, () -> mock(NotificationDeliveryDataLoader.class))
        .withBean(NotificationRendererRegistry.class, () -> mock(NotificationRendererRegistry.class))
        .withBean(NotificationPayloadCleanupService.class, () -> mock(NotificationPayloadCleanupService.class))
        .withPropertyValues(
            "spring.mail.host=localhost", "spring.mail.port=1025", "spring.mail.protocol=smtp",
            "spring.mail.properties.mail.smtp.auth=false",
            "spring.mail.properties.mail.smtp.connectiontimeout=5000",
            "spring.mail.properties.mail.smtp.timeout=10000",
            "spring.mail.properties.mail.smtp.writetimeout=10000",
            "notification.mail.mode=CAPTURE",
            "notification.mail.from-address=notifications@sanigest.local",
            "notification.mail.from-name=SaniGest");

    @Test
    void workerIsDisabledByDefault() {
        runner.withPropertyValues("notification.mail.enabled=true").run(ctx -> {
            assertNull(ctx.getStartupFailure());
            assertFalse(ctx.getBean(NotificationDeliveryProperties.class).enabled());
            assertTrue(ctx.getBeansOfType(NotificationDeliveryWorker.class).isEmpty());
            assertTrue(ctx.getBeansOfType(NotificationDeliveryScheduler.class).isEmpty());
            assertEquals(1, ctx.getBeansOfType(NotificationPayloadCleanupScheduler.class).size(), "independent cleanup");
        });
    }

    @Test
    void tc07WorkerNeedsBothDeliveryAndMailEnabled() {
        runner.withPropertyValues("notification.delivery.enabled=true", "notification.mail.enabled=false").run(ctx -> {
            assertNull(ctx.getStartupFailure());
            assertTrue(ctx.getBeansOfType(NotificationDeliveryWorker.class).isEmpty(), "without sending there is no worker");
            assertTrue(ctx.getBeansOfType(NotificationDeliveryScheduler.class).isEmpty());
        });
        runner.withPropertyValues("notification.delivery.enabled=true", "notification.mail.enabled=true").run(ctx -> {
            assertNull(ctx.getStartupFailure());
            assertEquals(1, ctx.getBeansOfType(NotificationDeliveryWorker.class).size());
            assertEquals(1, ctx.getBeansOfType(NotificationDeliveryScheduler.class).size());
            assertTrue(ctx.containsBean("notificationDeliveryHealthIndicator"));
        });
    }

    @Test
    void tc08ExternalSmtpIsRejectedAtStartupEvenWithTheWorkerEnabled() {
        runner.withPropertyValues("notification.delivery.enabled=true", "notification.mail.enabled=true",
                "spring.mail.host=smtp.gmail.com", "spring.mail.port=587")
            .run(ctx -> assertNotNull(ctx.getStartupFailure(), "no worker gets to talk to an external SMTP"));
    }

    @Test
    void leaseMustCoverTheSmtpTimeouts() {
        runner.withPropertyValues("notification.delivery.lease-duration=40s").run(ctx -> {
            assertNotNull(ctx.getStartupFailure());
            assertTrue(rootMessage(ctx.getStartupFailure()).contains("lease-duration"));
        });
        runner.withPropertyValues("notification.delivery.lease-duration=50s").run(ctx -> assertNull(ctx.getStartupFailure()));
    }

    @Test
    void invalidValuesAreRejected() {
        for (String invalid : new String[] {"notification.delivery.batch-size=0", "notification.delivery.batch-size=201",
            "notification.delivery.max-concurrency=0", "notification.delivery.max-concurrency=17",
            "notification.delivery.max-attempts=0", "notification.delivery.poll-interval=0s",
            "notification.delivery.initial-backoff=10m", "notification.delivery.shutdown-timeout=3m",
            "notification.delivery.cleanup-batch-size=0"}) {
            runner.withPropertyValues(invalid).run(ctx -> assertNotNull(ctx.getStartupFailure(), invalid));
        }
    }

    @Test
    void claimLimitNeverExceedsFreeCapacity() {
        var p = new NotificationDeliveryProperties(true, Duration.ofSeconds(2), 20, 3, Duration.ofMinutes(2), 5,
            Duration.ofSeconds(5), Duration.ofMinutes(5), false, Duration.ofSeconds(15), true, Duration.ofMinutes(5), 100);
        assertEquals(3, p.claimLimit(3));
        assertEquals(1, p.claimLimit(1));
        assertEquals(0, p.claimLimit(0));
        assertEquals(0, p.claimLimit(-1));
    }

    static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null) c = c.getCause();
        return String.valueOf(c.getMessage());
    }
}
