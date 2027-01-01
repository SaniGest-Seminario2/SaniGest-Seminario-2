package com.sanigest.authorization.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.config.properties.CurrentUserCacheProperties;
import com.sanigest.cache.config.CacheAutoConfiguration;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.user.UserServiceClient;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuthorizationAutoConfigurationTest {

    private final ApplicationContextRunner service = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration.class, AuthorizationAutoConfiguration.class));
    private final ApplicationContextRunner withClients = service
        .withBean(UserServiceClient.class, () -> mock(UserServiceClient.class))
        .withBean(CompanyServiceClient.class, () -> mock(CompanyServiceClient.class));

    @Test
    void registersBothWithTheConfiguredTtl() {
        withClients.withPropertyValues("sanigest.current-user-cache.ttl=30s").run(context -> {
            assertThat(context).hasSingleBean(CurrentUserResolver.class).hasSingleBean(CompanyPermissionClient.class);
            assertThat(context.getBean(CurrentUserCacheProperties.class).ttl()).isEqualTo(Duration.ofSeconds(30));
        });
    }

    @Test
    void doesNotStartWithoutTheGrpcClientsOrWithALongTtl() {
        service.run(context -> assertThat(context).hasFailed());
        withClients.withPropertyValues("sanigest.current-user-cache.ttl=11m").run(context -> assertThat(context).hasFailed());
    }
}
