package com.sanigest.security;

import com.sanigest.http.response.ApiResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper jsonMapper) throws Exception {
        var authenticationEntryPoint = new BearerTokenAuthenticationEntryPoint();
        var accessDeniedHandler = new BearerTokenAccessDeniedHandler();
        return http.csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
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
