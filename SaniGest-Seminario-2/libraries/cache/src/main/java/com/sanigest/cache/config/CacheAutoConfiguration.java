package com.sanigest.cache.config;

import com.sanigest.cache.config.properties.CacheProperties;
import com.sanigest.cache.service.CacheService;
import com.sanigest.cache.service.NoOpCacheService;
import com.sanigest.cache.service.RedisCacheService;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * Registers the service's {@link CacheService}: Redis with {@code sanigest.cache.enabled=true}; otherwise,
 * no-op.
 * A service that includes the library only needs to configure {@code spring.data.redis.*}.
 */
@AutoConfiguration(afterName = {
    "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
    "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
    "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration"})
@EnableConfigurationProperties(CacheProperties.class)
public class CacheAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(CacheService.class)
    @ConditionalOnProperty(prefix = "sanigest.cache", name = "enabled", havingValue = "true")
    CacheService redisCacheService(StringRedisTemplate redis, ObjectProvider<JsonMapper> json,
            CacheProperties properties, ObjectProvider<MeterRegistry> meters) {
        return new RedisCacheService(redis, json.getIfAvailable(() -> JsonMapper.builder().build()), properties,
            meters.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    @ConditionalOnMissingBean(CacheService.class)
    CacheService noOpCacheService() {
        return new NoOpCacheService();
    }
}
