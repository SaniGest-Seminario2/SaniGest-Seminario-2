package com.sanigest.grpc;

import io.grpc.Channel;
import io.grpc.ChannelCredentials;
import io.grpc.ClientInterceptor;
import io.grpc.ClientInterceptors;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.stub.AbstractStub;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Owns a reusable channel. Close it when the application shuts down. */
public final class GrpcClient implements AutoCloseable {
    private final ManagedChannel channel;
    private final Channel intercepted;

    /**
     * @param interceptors applied to every call on the channel (e.g. the service credential). The last one in the
     * list is the first to run.
     */
    public GrpcClient(String target, ChannelCredentials credentials, ClientInterceptor... interceptors) {
        if (target == null || target.isBlank()) throw new IllegalArgumentException("target is required");
        this.channel = Grpc.newChannelBuilder(target, Objects.requireNonNull(credentials, "credentials")).build();
        this.intercepted = ClientInterceptors.intercept(channel, interceptors);
    }

    /** Channel for creating stubs; includes the client's interceptors. */
    public Channel channel() { return intercepted; }

    /** Underlying managed channel, to query or control its lifecycle. */
    public ManagedChannel managedChannel() { return channel; }

    /** Apply a deadline to each call by using the returned generated stub. */
    public static <T extends AbstractStub<T>> T withTimeout(T stub, Duration timeout) {
        Objects.requireNonNull(stub, "stub");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("timeout must be positive");
        return stub.withDeadlineAfter(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    @Override public void close() {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) channel.shutdownNow();
        } catch (InterruptedException exception) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
