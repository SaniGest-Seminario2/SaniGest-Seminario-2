package com.sanigest.security;

import com.sanigest.http.response.ApiResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import com.sanigest.security.jwt.JwtValidationConfig;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared HTTP policy: every request requires a valid JWT, except the health GET queries used by Docker and by
 * monitoring ({@link #PUBLIC_HEALTH_ENDPOINTS}). The paths are exact: neither {@code /actuator/**}, nor other HTTP
 * methods, nor health subcomponents such as {@code /actuator/health/db} are opened.
 * <ul>
 *   <li><b>Stateless</b>: no HTTP session ({@link SessionCreationPolicy#STATELESS}); each request authenticates
 *       only with its access token. {@code JSESSIONID} is neither created nor read.</li>
 *   <li><b>CSRF disabled</b> with a justification: the credentials travel only in the
 *       {@code Authorization} header, never in cookies, so an unrelated site cannot make the browser
 *       attach them. If session cookies are ever used, CSRF must be turned on again.</li>
 *   <li>JWTs are validated with the rules in {@link JwtValidationConfig} (audience, type, subject) in addition to
 *       signature, issuer and validity.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Import(JwtValidationConfig.class)
public class SecurityConfig {

    /** The only paths accessible without authentication, and only with GET. show-details=never limits their content. */
    static final String[] PUBLIC_HEALTH_ENDPOINTS = {
        "/actuator/health",
        "/actuator/health/liveness",
        "/actuator/health/readiness"
    };

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper jsonMapper) throws Exception {
        var authenticationEntryPoint = new BearerTokenAuthenticationEntryPoint();
        var accessDeniedHandler = new BearerTokenAccessDeniedHandler();
        return http.csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable())
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, PUBLIC_HEALTH_ENDPOINTS).permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> {})
                .authenticationEntryPoint((request, response, exception) -> {
                    authenticationEntryPoint.commence(request, response, exception);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    jsonMapper.writeValue(response.getWriter(), ApiResponse.error("Se requiere autenticación", null));
                })
                .accessDeniedHandler((request, response, exception) -> {
                    accessDeniedHandler.handle(request, response, exception);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    jsonMapper.writeValue(response.getWriter(), ApiResponse.error("Acceso denegado", null));
                })).build();
    }
}
