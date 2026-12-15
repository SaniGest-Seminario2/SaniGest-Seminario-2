package com.sanigest.security.service;

import java.util.List;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Autenticación de servicio <b>entrante</b> de un servidor gRPC: qué servicios pueden llamarlo y a qué métodos.
 * <p>
 * Cada llamada debe traer, además del JWT del usuario en {@code authorization}, un token client credentials en
 * {@code x-service-authorization} con {@code aud} = {@link #audience()}, el scope {@link #requiredScope()} y un
 * {@code azp} presente en {@link #callers()} con permiso para el método. No hay modo "deshabilitado": un servidor sin
 * esta configuración no arranca.
 *
 * @param audience      audiencia de este servicio (p. ej. {@code sanigest-user-service})
 * @param requiredScope scope que el cliente confidencial recibe solo si se le asignó este destino
 * @param callers       matriz llamador → métodos gRPC completos ({@code paquete.Servicio/Metodo}); {@code Servicio/*}
 *                      permite todos los métodos de ese servicio
 */
@ConfigurationProperties("sanigest.security.service-auth")
public record ServiceAuthenticationProperties(String audience, String requiredScope,
                                              @DefaultValue List<Caller> callers) {

    public ServiceAuthenticationProperties {
        requireText(audience, "sanigest.security.service-auth.audience");
        requireText(requiredScope, "sanigest.security.service-auth.required-scope");
        callers = List.copyOf(Objects.requireNonNull(callers, "callers"));
        if (callers.isEmpty()) {
            throw new IllegalArgumentException("sanigest.security.service-auth.callers no puede estar vacío");
        }
        if (callers.stream().map(Caller::clientId).distinct().count() != callers.size()) {
            throw new IllegalArgumentException("sanigest.security.service-auth.callers tiene clientes repetidos");
        }
    }

    /** {@code true} si {@code clientId} puede invocar {@code fullMethodName}. Deniega por defecto. */
    public boolean allows(String clientId, String fullMethodName) {
        if (clientId == null || fullMethodName == null) {
            return false;
        }
        return callers.stream().filter(c -> c.clientId().equals(clientId))
            .anyMatch(c -> c.allows(fullMethodName));
    }

    /** Un servicio llamador y los métodos que puede invocar. */
    public record Caller(String clientId, List<String> methods) {

        public Caller {
            requireText(clientId, "sanigest.security.service-auth.callers[].client-id");
            methods = List.copyOf(Objects.requireNonNull(methods, "methods"));
            if (methods.isEmpty()) {
                throw new IllegalArgumentException("Los métodos permitidos de " + clientId + " no pueden estar vacíos");
            }
            for (String method : methods) {
                requireText(method, "sanigest.security.service-auth.callers[].methods[]");
                int slash = method.indexOf('/');
                if (slash <= 0 || slash == method.length() - 1 || method.indexOf('/', slash + 1) >= 0) {
                    throw new IllegalArgumentException("Método gRPC inválido en la matriz de servicios: " + method);
                }
            }
        }

        boolean allows(String fullMethodName) {
            for (String method : methods) {
                if (method.endsWith("/*")) {
                    String service = method.substring(0, method.length() - 1);
                    if (fullMethodName.startsWith(service) && fullMethodName.indexOf('/', service.length()) < 0) {
                        return true;
                    }
                } else if (method.equals(fullMethodName)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " es obligatorio");
        }
    }
}
