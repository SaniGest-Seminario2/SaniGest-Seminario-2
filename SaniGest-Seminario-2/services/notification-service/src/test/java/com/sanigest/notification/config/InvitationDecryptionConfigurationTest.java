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
            .run(ctx -> {
                assertEquals(ConfiguredDecryptionKeyProvider.State.AVAILABLE, ctx.getBean(ConfiguredDecryptionKeyProvider.class).state());
                assertNotNull(ctx.getBean(DecryptionKeyProvider.class));
                assertEquals(Status.UP, health(ctx));
            });
    }

    @Test
    void invalidConfigurationStartsDegradedAndLogsOnceWithoutTheValue(CapturedOutput output) {
        String almostKey = InvitationEventFixtures.TEST_KEY_BASE64.substring(0, 30);
        runner.withPropertyValues("notification.invitation.decryption.enabled=true",
                "notification.invitation.decryption.key-id=invitation-key-v1",
                "notification.invitation.decryption.key=" + almostKey)
            .run(ctx -> {
                assertNull(ctx.getStartupFailure(), "the service starts");
                assertEquals(ConfiguredDecryptionKeyProvider.State.MISCONFIGURED, ctx.getBean(ConfiguredDecryptionKeyProvider.class).state());
                assertEquals(Status.DOWN, health(ctx));
            });
        String logs = output.getAll();
        assertEquals(1, logs.split("NOT available due to invalid configuration", -1).length - 1, "a single record");
        assertFalse(logs.contains(almostKey));
    }

    @Test
    void disabledByDefaultIsUnknownAndNeedsNoKeys() {
        runner.run(ctx -> {
            assertEquals(ConfiguredDecryptionKeyProvider.State.DISABLED, ctx.getBean(ConfiguredDecryptionKeyProvider.class).state());
            assertEquals(Status.UNKNOWN, health(ctx));
        });
    }

    private static Status health(org.springframework.context.ApplicationContext ctx) {
        return ctx.getBean("invitationDecryptionHealthIndicator", HealthIndicator.class).health(false).getStatus();
    }
}
