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
 * Política HTTP compartida: toda petición exige un JWT válido, salvo las consultas GET de salud usadas por Docker y
 * por la monitorización ({@link #PUBLIC_HEALTH_ENDPOINTS}). Las rutas son exactas: no se abre {@code /actuator/**},
 * ni otros métodos HTTP, ni subcomponentes de salud como {@code /actuator/health/db}.
 * <ul>
 *   <li><b>Stateless</b>: sin sesión HTTP ({@link SessionCreationPolicy#STATELESS}); cada petición se autentica
 *       solo con su access token. No se crea ni se lee {@code JSESSIONID}.</li>
 *   <li><b>CSRF deshabilitado</b> con justificación: las credenciales viajan únicamente en el header
 *       {@code Authorization}, nunca en cookies, así que un sitio ajeno no puede hacer que el navegador las
 *       adjunte. Si algún día se usan cookies de sesión, CSRF debe volver a activarse.</li>
 *   <li>Los JWT se validan con las reglas de {@link JwtValidationConfig} (audiencia, tipo, sujeto) además de
 *       firma, issuer y vigencia.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Import(JwtValidationConfig.class)
public class SecurityConfig {

    /** Únicas rutas accesibles sin autenticación, y solo con GET. Su contenido lo limita show-details=never. */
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
