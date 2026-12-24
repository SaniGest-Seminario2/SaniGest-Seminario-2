package com.sanigest.grpc.user;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.ChangePasswordRequest;
import com.sanigest.contract.user.v1.ChangePasswordResponse;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.GetUserProfilesRequest;
import com.sanigest.contract.user.v1.GetUserProfilesResponse;
import com.sanigest.contract.user.v1.UpdateCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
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

    public void updateCurrentUser(
        UpdateCurrentUserRequest request,
        String authorization,
        StreamObserver<UserResponse> observer
    ) {
        authenticatedStub(authorization)
            .updateCurrentUser(request, observer);
    }

    public void changePassword(
        ChangePasswordRequest request,
        String authorization,
        StreamObserver<ChangePasswordResponse> observer
    ) {
        authenticatedStub(authorization)
            .changePassword(request, observer);
    }

    /**
     * Variante bloqueante para servicios con modelo de hilos bloqueante (por ejemplo, Spring MVC + JPA).
     * Reutiliza el canal y queda acotada por el mismo deadline. No usar sobre event loops reactivos.
     * Si el hilo se interrumpe, gRPC cancela la llamada y lanza CANCELLED.
     *
     * @throws io.grpc.StatusRuntimeException con el código de estado devuelto o generado por gRPC
     */
    public UserResponse getCurrentUser(String authorization) {
        return GrpcClient.withTimeout(
                UserServiceGrpc.newBlockingStub(client.channel()),
                timeout
            )
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getCurrentUser(GetCurrentUserRequest.getDefaultInstance());
    }

    /**
     * Perfiles (nombre y correo) de los usuarios dados, opcionalmente filtrados por texto. Bloqueante y acotada por
     * el deadline; es una lectura, pero no se reintenta aquí. Solo la puede invocar un servicio autorizado en la
     * matriz {@code service-auth} de User Service.
     *
     * @throws io.grpc.StatusRuntimeException con el código de estado devuelto o generado por gRPC
     */
    public GetUserProfilesResponse getUserProfiles(GetUserProfilesRequest request, String authorization) {
        return GrpcClient.withTimeout(
                UserServiceGrpc.newBlockingStub(client.channel()),
                timeout
            )
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getUserProfiles(request);
    }

    private UserServiceGrpc.UserServiceStub authenticatedStub(
        String authorization
    ) {
        return GrpcClient.withTimeout(
                UserServiceGrpc.newStub(client.channel()),
                timeout
            )
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(
        String authorization
    ) {
        var metadata = new Metadata();

        metadata.put(
            AUTHORIZATION,
            Objects.requireNonNull(authorization)
        );

        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}