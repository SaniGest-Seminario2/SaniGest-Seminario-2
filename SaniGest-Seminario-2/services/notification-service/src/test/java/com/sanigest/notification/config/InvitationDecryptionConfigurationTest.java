package com.sanigest.notification.config;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.DecryptionKeyProvider;
import com.sanigest.notification.support.InvitationEventFixtures;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * §23: enabled with an invalid configuration → the context starts (the Inbox is not affected), the reason is
 * logged once without values and readiness stays DOWN; it never behaves as if it were available.
 */
@ExtendWith(OutputCaptureExtension.class)
class InvitationDecryptionConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(InvitationDecryptionConfiguration.class);

    @Test
    void validConfigurationIsUp() {
        runner.withPropertyValues("notification.invitation.decryption.enabled=true",
                "notification.invitation.decryption.key-id=invitation-key-v1",
                "notification.invitation.decryption.key=" + InvitationEventFixtures.TEST_KEY_BASE64)
            .run(context -> {
                assertEquals(ConfiguredDecryptionKeyProvider.State.AVAILABLE,
                    context.getBean(ConfiguredDecryptionKeyProvider.class).state());
                assertNotNull(context.getBean(DecryptionKeyProvider.class));
                assertEquals(Status.UP, health(context));
            });
    }

    @Test
    void invalidConfigurationStartsDegradedAndLogsOnceWithoutTheValue(CapturedOutput output) {
        String almostKey = InvitationEventFixtures.TEST_KEY_BASE64.substring(0, 30);
        runner.withPropertyValues("notification.invitation.decryption.enabled=true",
                "notification.invitation.decryption.key-id=invitation-key-v1",
                "notification.invitation.decryption.key=" + almostKey)
            .run(context -> {
                assertNull(context.getStartupFailure(), "the service starts");
                assertEquals(ConfiguredDecryptionKeyProvider.State.MISCONFIGURED,
                    context.getBean(ConfiguredDecryptionKeyProvider.class).state());
                assertEquals(Status.DOWN, health(context));
            });
        String logs = output.getAll();
        assertEquals(1, logs.split("NOT available due to invalid configuration", -1).length - 1, "a single record");
        assertFalse(logs.contains(almostKey));
    }

    @Test
    void disabledByDefaultIsUnknownAndNeedsNoKeys() {
        runner.run(context -> {
            assertEquals(ConfiguredDecryptionKeyProvider.State.DISABLED,
                context.getBean(ConfiguredDecryptionKeyProvider.class).state());
            assertEquals(Status.UNKNOWN, health(context));
        });
    }

    private static Status health(org.springframework.context.ApplicationContext applicationContext) {
        return applicationContext.getBean("invitationDecryptionHealthIndicator", HealthIndicator.class).health(false)
            .getStatus();
    }
}
