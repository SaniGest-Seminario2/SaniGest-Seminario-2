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
 * Correlation identifier of a request across gateway → services. It travels in the HTTP header
 * {@code X-Correlation-Id} and in the gRPC metadata {@code x-correlation-id}, and lives in the gRPC
 * {@link Context}.
 * <p>
 * It is <b>traceability</b> data, never security data: it neither authenticates nor authorizes anything. A received
 * value that does not satisfy {@link #isValid(String)} (length or characters) is discarded and a new one is
 * generated, so that the client cannot inject arbitrary text into logs or the audit.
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

    /** The received value if valid; otherwise, a new one. */
    public static String sanitizeOrGenerate(String value) {
        return isValid(value) ? value : UUID.randomUUID().toString();
    }

    /** Correlation of the current gRPC context, or {@code null} if there is none. */
    public static String current() {
        return CONTEXT_KEY.get();
    }

    /** Server interceptor: takes (or generates) the correlation from the metadata and publishes it in the {@link Context}. */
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

    /** Client interceptor: propagates the correlation of the current {@link Context}, if it exists and is valid. */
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
