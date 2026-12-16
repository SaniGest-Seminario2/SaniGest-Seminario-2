package com.sanigest.purchasing.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** El {@code CacheService} lo registra la librería {@code cache}; aquí solo las propiedades propias del servicio. */
@Configuration
@EnableConfigurationProperties(CurrentUserCacheProperties.class)
public class CacheConfig {
}
