package com.sanigest.grpc;

import io.grpc.BindableService;
import io.grpc.Grpc;
import io.grpc.Server;
import io.grpc.ServerCredentials;
import io.grpc.ServerServiceDefinition;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Owns the server and its lifecycle; port 0 selects an available port. */
public final class GrpcServer implements AutoCloseable {
    /** gRPC's own. */
    private static final int DEFAULT_MAX_MESSAGE_BYTES = 4 * 1024 * 1024;

    private final Server server;

    public GrpcServer(int port, ServerCredentials credentials, BindableService... services) {
        if (port < 0 || port > 65535) throw new IllegalArgumentException("invalid port");
        var builder = Grpc.newServerBuilderForPort(port, Objects.requireNonNull(credentials, "credentials"));
        for (var service : Objects.requireNonNull(services, "services")) builder.addService(Objects.requireNonNull(service, "service"));
        server = builder.build();
    }

    public GrpcServer(int port, ServerCredentials credentials, ServerServiceDefinition... services) {
        this(port, credentials, DEFAULT_MAX_MESSAGE_BYTES, services);
    }

    /** @param maxMessageBytes maximum size of each received message, for the services that accept files */
    public GrpcServer(int port, ServerCredentials credentials, int maxMessageBytes, ServerServiceDefinition... services) {
        if (port < 0 || port > 65535) throw new IllegalArgumentException("invalid port");
        var builder = Grpc.newServerBuilderForPort(port, Objects.requireNonNull(credentials, "credentials"))
            .maxInboundMessageSize(maxMessageBytes);
        for (var service : Objects.requireNonNull(services, "services")) builder.addService(Objects.requireNonNull(service, "service"));
        server = builder.build();
    }

    public GrpcServer start() throws IOException { server.start(); return this; }
    public int port() { return server.getPort(); }
    public void awaitTermination() throws InterruptedException { server.awaitTermination(); }

    @Override public void close() {
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) server.shutdownNow();
        } catch (InterruptedException exception) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
