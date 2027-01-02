package com.sanigest.company.config;

import com.sanigest.company.config.properties.CurrentUserCacheProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** The {@code cache} library registers the {@code CacheService}; only the service's own properties are here. */
@Configuration
@EnableConfigurationProperties(CurrentUserCacheProperties.class)
public class CacheConfig {
}
