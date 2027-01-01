package com.sanigest.gateway.controllers.user;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.ChangePasswordRequest;
import com.sanigest.contract.user.v1.ChangePasswordResponse;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UpdateCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.gateway.dtos.user.UserBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/users/me")
public class UserGatewayController {

    private final UserServiceClient client;

    public UserGatewayController(UserServiceClient client) {
        this.client = client;
    }

    @PostMapping("/bootstrap")
    @ResponseBodyType(UserBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> provisionCurrentUser(
        @RequestHeader(
            value = HttpHeaders.AUTHORIZATION,
            required = false
        ) String authorization
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorizedResponse();
        }

        return execute(
            observer -> client.bootstrapUser(
                BootstrapUserRequest.getDefaultInstance(),
                authorization,
                observer
            ),
            "User profile initialized"
        );
    }

    @GetMapping
    @ResponseBodyType(UserBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getCurrentUser(
        @RequestHeader(
            value = HttpHeaders.AUTHORIZATION,
            required = false
        ) String authorization
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorizedResponse();
        }

        return execute(
            observer -> client.getCurrentUser(
                GetCurrentUserRequest.getDefaultInstance(),
                authorization,
                observer
            ),
            "User profile retrieved"
        );
    }

    /**
     * The user's own phone number and language (docs/user-profile.md). Body: {@code {phone, locale}}, at least one;
     * an absent one does not change. A null or empty {@code phone} removes the phone number, and a
     * null or empty {@code locale} goes back to the company's language. Name and email belong to
     * Keycloak: here they are 400.
     */
    @PatchMapping
    @ResponseBodyType(UserBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> updateCurrentUser(
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody Mono<Map<String, Object>> body
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorizedResponse();
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("phone", "locale"));
            var request = UpdateCurrentUserRequest.newBuilder();
            if (json.isEmpty()) {
                validator.add("body: phoneOrLocaleRequired");
            }
            if (json.containsKey("phone")) {
                request.setPhone(validator.optionalText(json, "phone"));
            }
            if (json.containsKey("locale")) {
                request.setLocale(validator.optionalText(json, "locale"));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return GatewayGrpcCalls.unary("UpdateCurrentUser",
                observer -> client.updateCurrentUser(request.build(), authorization, observer),
                HttpStatus.OK, "Profile updated", UserGatewayController::toBody);
        });
    }

    /** Body: {@code {currentPassword, newPassword}}. A wrong current password is 400 on that field, not 401. */
    @PostMapping("/password")
    @ResponseBodyType(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> changePassword(
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody Mono<Map<String, Object>> body
    ) {
        if (isMissingAuthorization(authorization)) {
            return unauthorizedResponse();
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("currentPassword", "newPassword"));
            var request = ChangePasswordRequest.newBuilder()
                .setCurrentPassword(validator.requiredPassword(json, "currentPassword"))
                .setNewPassword(validator.requiredPassword(json, "newPassword"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return GatewayGrpcCalls.unary("ChangePassword",
                observer -> client.changePassword(request, authorization, observer),
                HttpStatus.OK, "Password updated", (ChangePasswordResponse response) -> null);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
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
                                        "Empty gRPC response"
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
    unauthorizedResponse() {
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