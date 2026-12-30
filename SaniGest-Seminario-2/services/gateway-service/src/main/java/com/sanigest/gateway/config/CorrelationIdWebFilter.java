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
 * Assigns a correlation identifier to each request: it reuses the client's {@code X-Correlation-Id} header only if
 * it has a safe format (it avoids log injection) and otherwise generates one. It is returned in the response, on
 * 401/403 too (that is why it runs before the security chain), and travels in the Reactor context to
 * {@link com.sanigest.gateway.grpc.GatewayGrpcCalls}, which propagates it to the services as gRPC metadata.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdWebFilter implements WebFilter {

    /** Key in the Reactor context and exchange attribute. */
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
