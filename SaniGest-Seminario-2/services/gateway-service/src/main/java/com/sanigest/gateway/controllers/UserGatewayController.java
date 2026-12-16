package com.sanigest.gateway.controllers;

import com.sanigest.errors.CommonErrors;
import com.google.protobuf.Timestamp;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;

import com.sanigest.errors.ErrorMapper;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.function.Consumer;

@RestController
@RequestMapping("/users/me")
public class UserGatewayController {

    private final UserServiceClient client;

    public UserGatewayController(UserServiceClient client) {
        this.client = client;
    }

    public record UserBody(
        String id,
        String firstName,
        String lastName,
        String email,
        String phone,
        String avatarUrl,
        boolean emailVerified,
        String locale,
        String timezone,
        String status,
        Instant createdAt,
        Instant updatedAt
    ) {}

    @PostMapping("/bootstrap")
    public Mono<ResponseEntity<ApiResponse<?>>> bootstrap(
        @RequestHeader(
            value = HttpHeaders.AUTHORIZATION,
            required = false
        ) String authorization
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorized();
        }

        return execute(
            observer -> client.bootstrapUser(
                BootstrapUserRequest.getDefaultInstance(),
                authorization,
                observer
            ),
            "Perfil de usuario inicializado correctamente"
        );
    }

    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> getCurrentUser(
        @RequestHeader(
            value = HttpHeaders.AUTHORIZATION,
            required = false
        ) String authorization
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorized();
        }

        return execute(
            observer -> client.getCurrentUser(
                GetCurrentUserRequest.getDefaultInstance(),
                authorization,
                observer
            ),
            "Perfil de usuario obtenido correctamente"
        );
    }

    private Mono<ResponseEntity<ApiResponse<?>>> execute(
        Consumer<StreamObserver<UserResponse>> operation,
        String message
    ) {
        return Mono.<UserResponse>create(sink -> {

            Context.CancellableContext context =
                Context.current().withCancellation();

            sink.onDispose(() -> context.cancel(null));

            context.run(() -> operation.accept(
                new StreamObserver<UserResponse>() {

                    private UserResponse result;

                    @Override
                    public void onNext(UserResponse response) {
                        result = response;
                    }

                    @Override
                    public void onError(Throwable error) {
                        sink.error(error);
                    }

                    @Override
                    public void onCompleted() {
                        if (result == null) {
                            sink.error(
                                io.grpc.Status.INTERNAL
                                    .withDescription(
                                        "Respuesta gRPC vacía"
                                    )
                                    .asRuntimeException()
                            );
                        } else {
                            sink.success(result);
                        }
                    }
                }
            ));

        }).<ResponseEntity<ApiResponse<?>>>map(
            response -> ResponseEntity.ok(
                ApiResponse.success(
                    message,
                    toBody(response)
                )
            )
        ).onErrorResume(
            StatusRuntimeException.class,
            error -> {

                var mapped =
                    ErrorMapper.toHttp(error.getStatus());

                return Mono.just(
                    ResponseEntity
                        .status(mapped.status())
                        .body(
                            ApiResponse.error(
                                mapped.message(),
                                mapped.details()
                            )
                        )
                );
            }
        );
    }

    private static UserBody toBody(UserResponse user) {
        return new UserBody(
            user.getId(),
            user.getFirstName(),
            user.getLastName(),
            user.getEmail(),
            user.hasPhone()
                ? user.getPhone()
                : null,
            user.hasAvatarUrl()
                ? user.getAvatarUrl()
                : null,
            user.getEmailVerified(),
            user.getLocale(),
            user.getTimezone(),
            user.getStatus().name(),
            user.hasCreatedAt()
                ? toInstant(user.getCreatedAt())
                : null,
            user.hasUpdatedAt()
                ? toInstant(user.getUpdatedAt())
                : null
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(
            timestamp.getSeconds(),
            timestamp.getNanos()
        );
    }

    private static boolean isMissingAuthorization(
        String authorization
    ) {
        return authorization == null
            || authorization.isBlank();
    }

    private static Mono<ResponseEntity<ApiResponse<?>>>
    unauthorized() {
        return Mono.just(
            ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(
                    ApiResponse.error(
                        CommonErrors.AUTHENTICATION_REQUIRED,
                        null
                    )
                )
        );
    }
}