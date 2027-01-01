package com.sanigest.gateway.security;

import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.gateway.config.properties.GatewayCorsProperties;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.security.jwt.JwtValidationConfig;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP security of the gateway (WebFlux). It is the <b>first barrier</b>, not the only one: it validates the
 * access token with the same rules as the services ({@link JwtValidationConfig}: RS256 signature, issuer,
 * validity, audience {@code sanigest-api}, {@code typ=Bearer} and {@code sub}) and rejects with 401 before opening
 * any gRPC call.
 * The services validate the same token again, because they are reachable over gRPC without going through here.
 * <ul>
 *   <li>Public routes: only {@code GET} of {@code /actuator/health}, {@code /liveness} and
 *   {@code /readiness}.</li>
 *   <li>Stateless: {@link NoOpServerSecurityContextRepository}; without a session or cookies.</li>
 *   <li>CSRF disabled because the token only travels in {@code Authorization}, never in cookies.</li>
 *   <li>CORS restricted to the configured origins (frontend). Without browser credentials.</li>
 *   <li>No identity headers are propagated: the controllers only forward {@code Authorization} and the
 *       normalized {@code X-Correlation-Id}. An {@code X-User-Id}, {@code X-Company-Id} or roles header sent
 *       by the client never reaches the services.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
@EnableConfigurationProperties(GatewayCorsProperties.class)
@Import(JwtValidationConfig.class)
public class GatewaySecurityConfig {

    static final String[] PUBLIC_HEALTH_ENDPOINTS = {
        "/actuator/health",
        "/actuator/health/liveness",
        "/actuator/health/readiness"
    };

    @Bean
    SecurityWebFilterChain gatewaySecurityFilterChain(ServerHttpSecurity http, JsonMapper jsonMapper) {
        return http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
            .logout(ServerHttpSecurity.LogoutSpec::disable)
            .requestCache(cache -> cache.requestCache(org.springframework.security.web.server.savedrequest.NoOpServerRequestCache.getInstance()))
            .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
            .cors(cors -> {})
            .authorizeExchange(auth -> auth
                .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .pathMatchers(HttpMethod.GET, PUBLIC_HEALTH_ENDPOINTS).permitAll()
                .anyExchange().authenticated())
            .oauth2ResourceServer(oauth -> oauth
                .jwt(jwt -> {})
                // RFC 6750: WWW-Authenticate without describing the specific reason (it does not reveal which claim failed).
                .authenticationEntryPoint((exchange, exception) -> {
                    exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
                        exception instanceof OAuth2AuthenticationException ? "Bearer error=\"invalid_token\""
                        : "Bearer");
                    return write(exchange, HttpStatus.UNAUTHORIZED, CommonErrors.AUTHENTICATION_REQUIRED, jsonMapper);
                })
                .accessDeniedHandler((exchange, exception) -> {
                    exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"insufficient_scope\"");
                    return write(exchange, HttpStatus.FORBIDDEN, "Access denied", jsonMapper);
                }))
            .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayCorsProperties properties) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // Idempotency-Key: idempotent creations of purchases and expenses (POST /companies/{id}/purchases) and
        // of invoices (POST /companies/{id}/invoices).
        cors.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "X-Correlation-Id",
            "Idempotency-Key"));
        cors.setExposedHeaders(List.of("X-Correlation-Id"));
        // Bearer token in a header: the browser does not need to send cookies.
        cors.setAllowCredentials(false);
        cors.setMaxAge(properties.maxAge());
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    private static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String message, JsonMapper json) {
        var response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body = json.writeValueAsString(ApiResponse.error(message, null)).getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }
}
