package com.sanigest.security.service;

import java.util.List;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * <b>Incoming</b> service authentication of a gRPC server: which services can call it and which methods.
 * <p>
 * Besides the user's JWT in {@code authorization}, each call must bring a client credentials token in
 * {@code x-service-authorization} with {@code aud} = {@link #audience()}, the scope {@link #requiredScope()} and an
 * {@code azp} present in {@link #callers()} with permission for the method. There is no "disabled" mode: a server
 * without this configuration does not start.
 *
 * @param audience      audience of this service (e.g. {@code sanigest-user-service})
 * @param requiredScope scope the confidential client receives only if this target was assigned to it
 * @param callers       caller → full gRPC methods matrix ({@code paquete.Servicio/Metodo}); {@code Servicio/*}
 *                      allows all the methods of that service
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

    /** {@code true} if {@code clientId} can call {@code fullMethodName}. Denies by default. */
    public boolean allows(String clientId, String fullMethodName) {
        if (clientId == null || fullMethodName == null) {
            return false;
        }
        return callers.stream().filter(c -> c.clientId().equals(clientId))
            .anyMatch(c -> c.allows(fullMethodName));
    }

    /** A calling service and the methods it can call. */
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
