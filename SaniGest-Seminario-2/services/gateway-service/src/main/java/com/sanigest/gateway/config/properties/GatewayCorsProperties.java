package com.sanigest.gateway.config.properties;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Browser origins authorized to call the gateway. It does not accept wildcards: a {@code *} together with a token
 * in {@code Authorization} would allow any site to use the API from an authenticated user's browser if the token
 * ever became exposed on the page.
 *
 * @param allowedOrigins exact origins ({@code scheme://host[:port]})
 * @param maxAge         cache of the preflight response in the browser
 */
@ConfigurationProperties("gateway.cors")
public record GatewayCorsProperties(
    @DefaultValue("http://localhost:3000") List<String> allowedOrigins,
    @DefaultValue("30m") Duration maxAge
) {

    public GatewayCorsProperties {
        allowedOrigins = List.copyOf(allowedOrigins);
        for (String origin : allowedOrigins) {
            if (origin == null || origin.isBlank() || origin.contains("*") || origin.endsWith("/")) {
                throw new IllegalArgumentException("gateway.cors.allowed-origins: invalid origin");
            }
        }
        if (maxAge == null || maxAge.isNegative()) {
            throw new IllegalArgumentException("gateway.cors.max-age must be positive");
        }
    }
}
