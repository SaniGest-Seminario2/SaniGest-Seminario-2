package com.sanigest.grpc;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.ForwardingClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Identificador de correlación de una solicitud a través de gateway → servicios. Viaja en el header HTTP
 * {@code X-Correlation-Id} y en la metadata gRPC {@code x-correlation-id}, y vive en el {@link Context} de gRPC.
 * <p>
 * Es un dato de <b>trazabilidad</b>, nunca de seguridad: no autentica ni autoriza nada. Un valor recibido que no
 * cumple {@link #isValid(String)} (longitud o caracteres) se descarta y se genera uno nuevo, para que el cliente no
 * pueda inyectar texto arbitrario en logs ni en la auditoría.
 */
public final class CorrelationId {

    public static final String HTTP_HEADER = "X-Correlation-Id";
    public static final Metadata.Key<String> METADATA_KEY =
        Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);
    public static final Context.Key<String> CONTEXT_KEY = Context.key("sanigest-correlation-id");

    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9._-]{8,64}$");

    private CorrelationId() {}

    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    /** El valor recibido si es válido; si no, uno nuevo. */
    public static String sanitizeOrGenerate(String value) {
        return isValid(value) ? value : UUID.randomUUID().toString();
    }

    /** Correlación del contexto gRPC actual, o {@code null} si no hay. */
    public static String current() {
        return CONTEXT_KEY.get();
    }

    /** Interceptor de servidor: toma (o genera) la correlación de la metadata y la publica en el {@link Context}. */
    public static ServerInterceptor serverInterceptor() {
        return new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                String id = sanitizeOrGenerate(headers.get(METADATA_KEY));
                return Contexts.interceptCall(Context.current().withValue(CONTEXT_KEY, id), call, headers, next);
            }
        };
    }

    /** Interceptor de cliente: propaga la correlación del {@link Context} actual, si existe y es válida. */
    public static ClientInterceptor clientInterceptor() {
        return new ClientInterceptor() {
            @Override
            public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions options,
                    Channel next) {
                return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, options)) {
                    @Override
                    public void start(Listener<R> listener, Metadata headers) {
                        String id = current();
                        if (isValid(id)) {
                            headers.put(METADATA_KEY, id);
                        }
                        super.start(listener, headers);
                    }
                };
            }
        };
    }
}
