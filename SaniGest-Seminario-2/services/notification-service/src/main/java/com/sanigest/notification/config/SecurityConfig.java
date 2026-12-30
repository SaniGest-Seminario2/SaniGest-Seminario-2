package com.sanigest.notification.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Notification Service is internal and has no business endpoints or clients to authenticate. The HTTP surface
 * is limited to {@code GET /actuator/health(/**)} and {@code GET /actuator/info}; any other request is denied
 * (403). Without sessions, login form or HTTP Basic.
 * <p>
 * The {@code security} library's JWT {@code SecurityConfig} is not reused because it would require Keycloak
 * for a service without user calls. If operations are exposed in the future, they must be protected with the
 * common JWT strategy.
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
