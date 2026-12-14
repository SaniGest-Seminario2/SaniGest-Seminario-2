package com.sanigest.notification.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Notification Service es interno y no tiene endpoints de negocio ni clientes que autenticar. La superficie
 * HTTP se limita a {@code GET /actuator/health(/**)} y {@code GET /actuator/info}; cualquier otra petición
 * se deniega (403). Sin sesiones, formulario de login ni HTTP Basic.
 * <p>
 * No se reutiliza el {@code SecurityConfig} JWT de la librería {@code security} porque exigiría Keycloak para
 * un servicio sin llamadas de usuarios. Si en el futuro se exponen operaciones, deberán protegerse con la
 * estrategia JWT común.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(csrf -> csrf.disable())
            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable())
            .logout(logout -> logout.disable())
            .requestCache(cache -> cache.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .anyRequest().denyAll())
            .build();
    }
}
