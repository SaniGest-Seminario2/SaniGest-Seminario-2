package com.sanigest.company.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import com.sanigest.company.config.InvitationConfig;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InvitationPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(InvitationConfig.class);

    @Test
    void defaultsTo48Hours() {
        runner.run(context -> {
            var properties = context.getBean(InvitationProperties.class);
            assertThat(properties.ttl()).isEqualTo(Duration.ofHours(48));
            assertThat(properties.expirationFrom(Instant.parse("2026-01-10T12:00:00Z")))
                .isEqualTo(Instant.parse("2026-01-12T12:00:00Z"));
        });
    }

    @Test
    void bindsConfiguredDuration() {
        runner.withPropertyValues("company.invitation.ttl=72h")
            .run(context -> assertThat(context.getBean(InvitationProperties.class).ttl()).isEqualTo(Duration.ofHours(72)));
    }

    @Test
    void acceptsLimits() {
        runner.withPropertyValues("company.invitation.ttl=1m").run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("company.invitation.ttl=7d").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void rejectsOutOfRangeDurations() {
        for (String ttl : new String[] {"0s", "-1h", "48", "59s", "8d", "7d1s"}) {
            runner.withPropertyValues("company.invitation.ttl=" + ttl)
                .run(context -> assertThat(context).as(ttl).hasFailed());
        }
    }
}
