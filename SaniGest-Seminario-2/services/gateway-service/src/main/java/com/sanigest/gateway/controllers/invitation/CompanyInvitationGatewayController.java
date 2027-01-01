package com.sanigest.gateway.controllers.invitation;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.gateway.dtos.invitation.CompanyInvitationBody;
import com.sanigest.gateway.dtos.invitation.CreateInvitationBody;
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

import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * REST adapter of {@code CreateInvitation}. It neither authenticates nor authorizes: it forwards the original
 * {@code Authorization} header to Company Service, which validates the JWT, resolves the actor and applies RBAC
 * and the delegation policy.
 * Only the request's form is validated here.
 * <p>
 * 201 means that the invitation and its event were committed in PostgreSQL; the email is delivered later,
 * asynchronously. It is not retried: if the call ends because of the deadline, the invitation may have been
 * recorded and a new attempt will get 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/invitations")
public class CompanyInvitationGatewayController {

    static final String CREATED_MESSAGE = "Invitation created";
    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationGatewayController.class);

    private final CompanyServiceClient client;
    private final Validator validator;

    public CompanyInvitationGatewayController(CompanyServiceClient client, Validator validator) {
        this.client = client;
        this.validator = validator;
    }

    @PostMapping
    @ResponseBodyType(CompanyInvitationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> createInvitation(
        @PathVariable("companyId") String companyId,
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
                var value = parse(companyId, json, problems);
                if (!problems.isEmpty()) {
                    return Mono.just(errorResponse(400, "Validation error", String.join("; ", problems)));
                }
                var request = CreateInvitationRequest.newBuilder()
                    .setCompanyId(Long.parseLong(companyId))
                    .setEmail(value.email())
                    .setRole(toProto(value.role()))
                    .build();
                return send(request, authorization);
            })
            .switchIfEmpty(Mono.fromSupplier(CompanyInvitationGatewayController::invalidBody))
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

    private Mono<ResponseEntity<ApiResponse<?>>> send(CreateInvitationRequest request, String authorization) {
        long started = System.nanoTime();
        return Mono.<CompanyInvitationResponse>create(sink -> {
                Context.CancellableContext context = Context.current().withCancellation();
                // Cancellation or disconnection of the HTTP client: the gRPC call (which may have already committed) is canceled.
                sink.onDispose(() -> context.cancel(null));
                context.run(() -> client.createInvitation(request, authorization, new StreamObserver<>() {
                    private CompanyInvitationResponse result;

                    @Override public void onNext(CompanyInvitationResponse response) { result = response; }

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
            .<ResponseEntity<ApiResponse<?>>>map(response -> ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(CREATED_MESSAGE, toBody(response))))
            .doOnNext(responseEntity -> log.info("CreateInvitation: companyId={}, status=201, durationMs={}",
                request.getCompanyId(),
                elapsedMillis(started)))
            .onErrorResume(error -> {
                Status status = error instanceof StatusRuntimeException exception ? exception.getStatus()
                    : Status.INTERNAL;
                var mapped = ErrorMapper.toHttp(status);
                log.info("CreateInvitation: companyId={}, status={}, grpc={}, durationMs={}", request.getCompanyId(),
                    mapped.status(), status.getCode(), elapsedMillis(started));
                return Mono.just(errorResponse(mapped.status(), mapped.message(), mapped.details()));
            });
    }

    /**
     * Builds the DTO only with the allowed properties and accumulates in {@code problems} all the form errors
     * ({@code campo: mensaje}), in order: route, types, constraints, properties not allowed.
     */
    CreateInvitationBody parse(String companyId, Map<String, Object> json, List<String> problems) {
        if (!isPositiveLong(companyId)) {
            problems.add("companyId: positiveId");
        }
        var typeErrors = new ArrayList<String>();
        var body = new CreateInvitationBody(parseText(json, "email", typeErrors), parseText(json, "role", typeErrors));
        problems.addAll(typeErrors.stream().map(field -> field + ": mustBeText").toList());

        var errors = new ValidationErrors();
        errors.validate(validator, body, typeErrors.toArray(String[]::new));
        if (errors.hasErrors()) {
            problems.add(errors.details());
        }
        json.keySet().stream()
            .filter(name -> !CreateInvitationBody.ALLOWED_PROPERTIES.contains(name))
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

    private static boolean isPositiveLong(String value) {
        try {
            return Long.parseLong(value) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static String truncate(String name) {
        return name.length() <= 40 ? name : name.substring(0, 40) + "…";
    }

    static CompanyRole toProto(String role) {
        return switch (role) {
            case "OWNER" -> CompanyRole.COMPANY_ROLE_OWNER;
            case "ADMIN" -> CompanyRole.COMPANY_ROLE_ADMIN;
            case "BILLER" -> CompanyRole.COMPANY_ROLE_BILLER;
            case "CASHIER" -> CompanyRole.COMPANY_ROLE_CASHIER;
            case "SELLER" -> CompanyRole.COMPANY_ROLE_SELLER;
            case "PURCHASING_MANAGER" -> CompanyRole.COMPANY_ROLE_PURCHASING_MANAGER;
            case "ACCOUNTANT" -> CompanyRole.COMPANY_ROLE_ACCOUNTANT;
            case "VIEWER" -> CompanyRole.COMPANY_ROLE_VIEWER;
            default -> throw new IllegalArgumentException("Unknown role");
        };
    }

    static String toRest(CompanyRole role) {
        return switch (role) {
            case COMPANY_ROLE_OWNER -> "OWNER";
            case COMPANY_ROLE_ADMIN -> "ADMIN";
            case COMPANY_ROLE_BILLER -> "BILLER";
            case COMPANY_ROLE_CASHIER -> "CASHIER";
            case COMPANY_ROLE_SELLER -> "SELLER";
            case COMPANY_ROLE_PURCHASING_MANAGER -> "PURCHASING_MANAGER";
            case COMPANY_ROLE_ACCOUNTANT -> "ACCOUNTANT";
            case COMPANY_ROLE_VIEWER -> "VIEWER";
            case COMPANY_ROLE_UNSPECIFIED, UNRECOGNIZED -> throw unexpectedResponse();
        };
    }

    static String toRest(com.sanigest.contract.company.v1.InvitationStatus status) {
        return switch (status) {
            case INVITATION_STATUS_PENDING -> "PENDING";
            case INVITATION_STATUS_ACCEPTED -> "ACCEPTED";
            case INVITATION_STATUS_EXPIRED -> "EXPIRED";
            case INVITATION_STATUS_REVOKED -> "REVOKED";
            case INVITATION_STATUS_DECLINED -> "DECLINED";
            case INVITATION_STATUS_UNSPECIFIED, UNRECOGNIZED -> throw unexpectedResponse();
        };
    }

    static CompanyInvitationBody toBody(CompanyInvitationResponse response) {
        return new CompanyInvitationBody(
            response.getId(),
            response.getCompanyId(),
            response.getEmail(),
            toRest(response.getRole()),
            toRest(response.getStatus()),
            response.getInvitedBy(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasExpiresAt() ? toInstant(response.getExpiresAt()) : null);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    /** Company Service responded with a value this Gateway does not know (misaligned contracts). */
    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Company Service").asRuntimeException();
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static ResponseEntity<ApiResponse<?>> errorResponse(int status, String message, Object details) {
        return ResponseEntity.status(status).body(ApiResponse.error(message, details));
    }
}
