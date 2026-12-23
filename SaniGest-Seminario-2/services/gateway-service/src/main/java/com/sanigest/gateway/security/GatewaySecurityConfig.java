package com.sanigest.gateway.security;

import com.sanigest.errors.CommonErrors;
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
 * Seguridad HTTP del gateway (WebFlux). Es la <b>primera barrera</b>, no la única: valida el access token con las
 * mismas reglas que los servicios ({@link JwtValidationConfig}: firma RS256, issuer, vigencia, audiencia
 * {@code sanigest-api}, {@code typ=Bearer} y {@code sub}) y rechaza con 401 antes de abrir ninguna llamada gRPC.
 * Los servicios vuelven a validar el mismo token, porque son alcanzables por gRPC sin pasar por aquí.
 * <ul>
 *   <li>Rutas públicas: solo {@code GET} de {@code /actuator/health}, {@code /liveness} y {@code /readiness}.</li>
 *   <li>Stateless: {@link NoOpServerSecurityContextRepository}; sin sesión ni cookies.</li>
 *   <li>CSRF deshabilitado porque el token viaja solo en {@code Authorization}, nunca en cookies.</li>
 *   <li>CORS restringido a los orígenes configurados (frontend). Sin credenciales de navegador.</li>
 *   <li>No se propagan headers de identidad: los controladores reenvían únicamente {@code Authorization} y el
 *       {@code X-Correlation-Id} normalizado. Un header {@code X-User-Id}, {@code X-Company-Id} o de roles enviado
 *       por el cliente nunca llega a los servicios.</li>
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
                // RFC 6750: WWW-Authenticate sin describir el motivo concreto (no se revela qué claim falló).
                .authenticationEntryPoint((exchange, ex) -> {
                    exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
                        ex instanceof OAuth2AuthenticationException ? "Bearer error=\"invalid_token\"" : "Bearer");
                    return write(exchange, HttpStatus.UNAUTHORIZED, CommonErrors.AUTHENTICATION_REQUIRED, jsonMapper);
                })
                .accessDeniedHandler((exchange, ex) -> {
                    exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"insufficient_scope\"");
                    return write(exchange, HttpStatus.FORBIDDEN, "Acceso denegado", jsonMapper);
                }))
            .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayCorsProperties properties) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // Idempotency-Key: altas idempotentes de compras y gastos (POST /companies/{id}/purchases) y de facturas
        // (POST /companies/{id}/invoices).
        cors.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "X-Correlation-Id",
            "Idempotency-Key"));
        cors.setExposedHeaders(List.of("X-Correlation-Id"));
        // Bearer token en header: el navegador no necesita enviar cookies.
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
