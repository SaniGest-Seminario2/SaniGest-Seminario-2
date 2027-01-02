package com.sanigest.gateway.controllers.invitation;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.gateway.dtos.invitation.AcceptInvitationBody;
import com.sanigest.gateway.dtos.invitation.AcceptedInvitationBody;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.ValidationErrors;

import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebInputException;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * REST adapter of {@code AcceptInvitation}. It neither authenticates nor authorizes: it forwards the original
 * {@code Authorization} header (the recipient's JWT) to Company Service, which validates the JWT, resolves the
 * internal identity and applies all the rules. Only the request's form is validated here.
 * <p>
 * The body contains the invitation token, a secret, when coming from the email's link. With {@code {}} it is accepted
 * without a token: Company Service authorizes with the verified email, as when declining.
 * <ul>
 *   <li>It is only accepted in the body of a POST (never in the URL, query or headers).</li>
 *   <li>Neither the body, nor the token, nor the gRPC request, nor the {@code Authorization} header is logged. This
 *       controller's logs only carry the result and the duration.</li>
 *   <li>The validation errors do not repeat the received value.</li>
 *   <li>All the responses carry {@code Cache-Control: no-store}.</li>
 * </ul>
 * 200 means that the membership and the acceptance were committed (or already were for this same user: the operation
 * is idempotent). It is not retried: if the call ends because of the deadline, it may have been committed, and
 * repeating it returns the same result.
 */
@RestController
@RequestMapping("/invitations")
public class InvitationGatewayController {

    static final String ACCEPTED_MESSAGE = "Invitation accepted";
    private static final Logger log = LoggerFactory.getLogger(InvitationGatewayController.class);

    private final CompanyServiceClient client;
    private final Validator validator;

    public InvitationGatewayController(CompanyServiceClient client, Validator validator) {
        this.client = client;
        this.validator = validator;
    }

    @PostMapping("/{invitationId}/accept")
    @ResponseBodyType(AcceptedInvitationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> acceptInvitation(
        @PathVariable("invitationId") String invitationId,
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody Mono<Map<String, Object>> body
    ) {
        if (authorization == null || authorization.isBlank()) {
            return Mono.just(errorResponse(HttpStatus.UNAUTHORIZED.value(), CommonErrors.AUTHENTICATION_REQUIRED,
                null));
        }
        // The body is decoded after checking the header: without credentials it is always 401.
        return body
            .<ResponseEntity<ApiResponse<?>>>flatMap(json -> {
                var problems = new ArrayList<String>();
                var value = parse(invitationId, json, problems);
                if (!problems.isEmpty()) {
                    return Mono.just(errorResponse(400, "Validation error", String.join("; ", problems)));
                }
                var request = AcceptInvitationRequest.newBuilder()
                    .setInvitationId(invitationId);
                if (value.token() != null) {
                    request.setToken(value.token());
                }
                return send(request.build(), authorization);
            })
            .switchIfEmpty(Mono.fromSupplier(InvitationGatewayController::invalidBody))
            .onErrorResume(ServerWebInputException.class, exception -> Mono.just(invalidBody()));
    }

    /** Response in the standard format when the Content-Type is not JSON (only for this controller). */
    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }

    private static ResponseEntity<ApiResponse<?>> invalidBody() {
        return errorResponse(400, "Validation error", "body: invalidBody");
    }

    private Mono<ResponseEntity<ApiResponse<?>>> send(AcceptInvitationRequest request, String authorization) {
        long started = System.nanoTime();
        return Mono.<AcceptInvitationResponse>create(sink -> {
                Context.CancellableContext context = Context.current().withCancellation();
                // Cancellation or disconnection of the HTTP client: the gRPC call (which may have already committed) is canceled.
                sink.onDispose(() -> context.cancel(null));
                context.run(() -> client.acceptInvitation(request, authorization, new StreamObserver<>() {
                    private AcceptInvitationResponse result;

                    @Override public void onNext(AcceptInvitationResponse response) { result = response; }

                    @Override public void onError(Throwable error) { sink.error(error); }

                    @Override public void onCompleted() {
                        if (result == null) {
                            sink.error(Status.INTERNAL.withDescription("Empty gRPC response").asRuntimeException());
                        } else {
                            sink.success(result);
                        }
                    }
                }));
            })
            .<ResponseEntity<ApiResponse<?>>>map(response -> ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(ACCEPTED_MESSAGE, toBody(response))))
            .doOnNext(responseEntity -> log.info("AcceptInvitation: status=200, durationMs={}", elapsedMillis(started)))
            .onErrorResume(error -> {
                Status status = error instanceof StatusRuntimeException exception ? exception.getStatus()
                    : Status.INTERNAL;
                var mapped = ErrorMapper.toHttp(status);
                log.info("AcceptInvitation: status={}, grpc={}, durationMs={}", mapped.status(), status.getCode(),
                    elapsedMillis(started));
                return Mono.just(errorResponse(mapped.status(), mapped.message(), mapped.details()));
            });
    }

    /**
     * Builds the DTO only with {@code token} and accumulates in {@code problems} all the form errors
     * ({@code campo: mensaje}), in order: route, types, constraints, properties not allowed. No message
     * includes the received value.
     */
    AcceptInvitationBody parse(String invitationId, Map<String, Object> json, List<String> problems) {
        if (!isCanonicalUuid(invitationId)) {
            problems.add("invitationId: invalidUuid");
        }
        var typeErrors = new ArrayList<String>();
        var body = new AcceptInvitationBody(parseText(json, "token", typeErrors));
        problems.addAll(typeErrors.stream().map(field -> field + ": mustBeText").toList());

        var errors = new ValidationErrors();
        errors.validate(validator, body, typeErrors.toArray(String[]::new));
        if (errors.hasErrors()) {
            problems.add(errors.details());
        }
        json.keySet().stream()
            .filter(name -> !AcceptInvitationBody.ALLOWED_PROPERTIES.contains(name))
            .sorted()
            .map(name -> truncate(name) + ": fieldNotAllowed")
            .forEach(problems::add);
        return body;
    }

    private static String parseText(Map<String, Object> json, String field, List<String> typeErrors) {
        Object value = json.get(field);
        if (value == null || value instanceof String) {
            return (String) value;
        }
        typeErrors.add(field);
        return null;
    }

    static boolean isCanonicalUuid(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String truncate(String name) {
        return name.length() <= 40 ? name : name.substring(0, 40) + "…";
    }

    static String toRest(MembershipStatus status) {
        return switch (status) {
            case MEMBERSHIP_STATUS_ACTIVE -> "ACTIVE";
            case MEMBERSHIP_STATUS_SUSPENDED -> "SUSPENDED";
            case MEMBERSHIP_STATUS_INACTIVE -> "INACTIVE";
            case MEMBERSHIP_STATUS_UNSPECIFIED, UNRECOGNIZED -> throw Status.INTERNAL
                .withDescription("Unrecognized response from Company Service").asRuntimeException();
        };
    }

    static AcceptedInvitationBody toBody(AcceptInvitationResponse response) {
        return new AcceptedInvitationBody(
            response.getInvitationId(),
            response.getMembershipId(),
            response.getCompanyId(),
            response.getUserId(),
            CompanyRestMapper.toRole(response.getRole()),
            toRest(response.getMembershipStatus()),
            CompanyRestMapper.invitationStatus(response.getInvitationStatus()),
            response.hasAcceptedAt() ? toInstant(response.getAcceptedAt()) : null);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /** All of this operation's responses are {@code no-store}: the request carries a secret. */
    private static ResponseEntity<ApiResponse<?>> errorResponse(int status, String message, Object details) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(ApiResponse.error(message, details));
    }
}
