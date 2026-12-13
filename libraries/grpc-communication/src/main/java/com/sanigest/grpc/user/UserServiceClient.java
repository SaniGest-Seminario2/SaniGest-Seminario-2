package com.sanigest.grpc.user;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.grpc.GrpcClient;

import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

public class UserServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of(
            "authorization",
            Metadata.ASCII_STRING_MARSHALLER
        );

    private final GrpcClient client;
    private final Duration timeout;

    public UserServiceClient(
        GrpcClient client,
        Duration timeout
    ) {
        this.client = Objects.requireNonNull(client);
        this.timeout = Objects.requireNonNull(timeout);

        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException(
                "timeout must be positive"
            );
        }
    }

    public void bootstrapUser(
        BootstrapUserRequest request,
        String authorization,
        StreamObserver<UserResponse> observer
    ) {
        authenticatedStub(authorization)
            .bootstrapUser(request, observer);
    }

    public void getCurrentUser(
        GetCurrentUserRequest request,
        String authorization,
        StreamObserver<UserResponse> observer
    ) {
        authenticatedStub(authorization)
            .getCurrentUser(request, observer);
    }

    private UserServiceGrpc.UserServiceStub authenticatedStub(
        String authorization
    ) {
        var metadata = new Metadata();

        metadata.put(
            AUTHORIZATION,
            Objects.requireNonNull(authorization)
        );

        return GrpcClient.withTimeout(
                UserServiceGrpc.newStub(client.channel()),
                timeout
            )
            .withInterceptors(
                MetadataUtils.newAttachHeadersInterceptor(
                    metadata
                )
            );
    }
}