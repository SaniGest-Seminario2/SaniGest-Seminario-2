package com.sanigest.gateway.config;

import com.sanigest.grpc.CorrelationId;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Asigna a cada solicitud un identificador de correlación: reutiliza el header {@code X-Correlation-Id} del cliente
 * solo si tiene un formato seguro (evita inyección en logs) y si no genera uno. Se devuelve en la respuesta, también
 * en los 401/403 (por eso corre antes que la cadena de seguridad), y viaja en el contexto de Reactor hasta
 * {@link com.sanigest.gateway.grpc.GatewayGrpcCalls}, que lo propaga a los servicios como metadata gRPC.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdWebFilter implements WebFilter {

    /** Clave en el contexto de Reactor y atributo del intercambio. */
    public static final String CONTEXT_KEY = "sanigest.correlationId";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String id = CorrelationId.sanitizeOrGenerate(
            exchange.getRequest().getHeaders().getFirst(CorrelationId.HTTP_HEADER));
        exchange.getAttributes().put(CONTEXT_KEY, id);
        exchange.getResponse().getHeaders().set(CorrelationId.HTTP_HEADER, id);
        return chain.filter(exchange).contextWrite(context -> context.put(CONTEXT_KEY, id));
    }
}
