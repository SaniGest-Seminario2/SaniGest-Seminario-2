package com.sanigest.gateway.config;

import com.sanigest.gateway.config.properties.RateLimitProperties;
import com.sanigest.gateway.filter.RateLimitWebFilter;
import com.sanigest.gateway.utils.ratelimit.RedisRequestCounter;
import com.sanigest.gateway.utils.ratelimit.RequestCounter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Only with {@code gateway.rate-limit.enabled=true}; otherwise, the gateway neither registers the filter nor uses Redis. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitProperties.class)
@ConditionalOnProperty(prefix = "gateway.rate-limit", name = "enabled", havingValue = "true")
public class RateLimitConfig {

    @Bean
    RequestCounter sanigestRequestCounter(ReactiveStringRedisTemplate redis) {
        return new RedisRequestCounter(redis);
    }

    @Bean
    RateLimitWebFilter rateLimitWebFilter(RequestCounter limiter, RateLimitProperties properties, JsonMapper json,
            ObjectProvider<MeterRegistry> meters) {
        return new RateLimitWebFilter(limiter, properties, json, Clock.systemUTC(),
            meters.getIfAvailable(SimpleMeterRegistry::new));
    }
}
