package com.sanigest.authorization.config;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.config.properties.CurrentUserCacheProperties;
import com.sanigest.cache.config.CacheAutoConfiguration;
import com.sanigest.cache.service.CacheService;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.user.UserServiceClient;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** The service only declares its gRPC clients: without them it does not start. */
@AutoConfiguration(after = CacheAutoConfiguration.class)
@EnableConfigurationProperties(CurrentUserCacheProperties.class)
public class AuthorizationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    CurrentUserResolver currentUserResolver(UserServiceClient users, CacheService cache, CurrentUserCacheProperties properties) {
        return new CurrentUserResolver(users, cache, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    CompanyPermissionClient companyPermissionClient(CompanyServiceClient companies) {
        return new CompanyPermissionClient(companies);
    }
}
