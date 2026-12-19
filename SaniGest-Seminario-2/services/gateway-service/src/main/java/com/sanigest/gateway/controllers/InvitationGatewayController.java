package com.sanigest.gateway.controllers;

import com.sanigest.errors.CommonErrors;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.gateway.dtos.AcceptInvitationBody;
import com.sanigest.gateway.dtos.AcceptedInvitationBody;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.ValidationErrors;

import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
 * Adaptador REST de {@code AcceptInvitation}. No autentica ni autoriza: reenvía el header {@code Authorization}
 * original (el JWT del destinatario) a Company Service, que valida el JWT, resuelve la identidad interna y aplica
 * todas las reglas. Aquí solo se valida la forma de la solicitud.
 * <p>
 * El cuerpo contiene el token de invitación, un secreto, cuando se llega desde el enlace del correo. Con {@code {}} se
 * acepta sin token: Company Service autoriza con el correo verificado, como al rechazar.
 * <ul>
 *   <li>Solo se acepta en el cuerpo de un POST (nunca en la URL, query ni headers).</li>
 *   <li>No se registra ni el cuerpo, ni el token, ni la solicitud gRPC, ni el header {@code Authorization}. Los
 *       logs de este controlador solo llevan el resultado y la duración.</li>
 *   <li>Los errores de validación no repiten el valor recibido.</li>
 *   <li>Todas las respuestas llevan {@code Cache-Control: no-store}.</li>
 * </ul>
 * 200 significa que la membresía y la aceptación quedaron confirmadas (o ya lo estaban para este mismo usuario:
 * la operación es idempotente). No se reintenta: si la llamada termina por deadline, pudo haberse confirmado, y
 * repetirla devuelve el mismo resultado.
 */
@RestController
@RequestMapping("/invitations")
public class InvitationGatewayController {

    static final String ACCEPTED_MESSAGE = "Invitación aceptada correctamente";
    private static final Logger log = LoggerFactory.getLogger(InvitationGatewayController.class);

    private final CompanyServiceClient client;
    private final Validator validator;

    public InvitationGatewayController(CompanyServiceClient client, Validator validator) {
        this.client = client;
        this.validator = validator;
    }

    @PostMapping("/{invitationId}/accept")
    public Mono<ResponseEntity<ApiResponse<?>>> acceptInvitation(
        @PathVariable("invitationId") String invitationId,
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody Mono<Map<String, Object>> body
    ) {
        if (authorization == null || authorization.isBlank()) {
            return Mono.just(error(HttpStatus.UNAUTHORIZED.value(), CommonErrors.AUTHENTICATION_REQUIRED, null));
        }
        // El cuerpo se decodifica después de comprobar el header: sin credenciales siempre es 401.
        return body
            .<ResponseEntity<ApiResponse<?>>>flatMap(json -> {
                var problems = new ArrayList<String>();
                var value = parse(invitationId, json, problems);
                if (!problems.isEmpty()) {
                    return Mono.just(error(400, "Error de validación", String.join("; ", problems)));
                }
                var request = AcceptInvitationRequest.newBuilder()
                    .setInvitationId(invitationId);
                if (value.token() != null) {
                    request.setToken(value.token());
                }
                return send(request.build(), authorization);
            })
            .switchIfEmpty(Mono.fromSupplier(InvitationGatewayController::invalidBody))
            .onErrorResume(ServerWebInputException.class, e -> Mono.just(invalidBody()));
    }

    /** Respuesta en el formato estándar cuando el Content-Type no es JSON (solo para este controlador). */
    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }

    private static ResponseEntity<ApiResponse<?>> invalidBody() {
        return error(400, "Error de validación", "body: El cuerpo de la solicitud debe ser un objeto JSON válido");
    }

    private Mono<ResponseEntity<ApiResponse<?>>> send(AcceptInvitationRequest request, String authorization) {
        long started = System.nanoTime();
        return Mono.<AcceptInvitationResponse>create(sink -> {
                Context.CancellableContext context = Context.current().withCancellation();
                // Cancelación o desconexión del cliente HTTP: se cancela la llamada gRPC (que puede haber confirmado ya).
                sink.onDispose(() -> context.cancel(null));
                context.run(() -> client.acceptInvitation(request, authorization, new StreamObserver<>() {
                    private AcceptInvitationResponse result;

                    @Override public void onNext(AcceptInvitationResponse response) { result = response; }

                    @Override public void onError(Throwable error) { sink.error(error); }

                    @Override public void onCompleted() {
                        if (result == null) {
                            sink.error(Status.INTERNAL.withDescription("Respuesta gRPC vacía").asRuntimeException());
                        } else {
                            sink.success(result);
                        }
                    }
                }));
            })
            .<ResponseEntity<ApiResponse<?>>>map(response -> ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(ACCEPTED_MESSAGE, toBody(response))))
            .doOnNext(r -> log.info("AcceptInvitation: status=200, durationMs={}", elapsedMillis(started)))
            .onErrorResume(error -> {
                Status status = error instanceof StatusRuntimeException e ? e.getStatus() : Status.INTERNAL;
                var mapped = ErrorMapper.toHttp(status);
                log.info("AcceptInvitation: status={}, grpc={}, durationMs={}", mapped.status(), status.getCode(),
                    elapsedMillis(started));
                return Mono.just(error(mapped.status(), mapped.message(), mapped.details()));
            });
    }

    /**
     * Construye el DTO solo con {@code token} y acumula en {@code problems} todos los errores de forma
     * ({@code campo: mensaje}), en orden: ruta, tipos, restricciones, propiedades no permitidas. Ningún mensaje
     * incluye el valor recibido.
     */
    AcceptInvitationBody parse(String invitationId, Map<String, Object> json, List<String> problems) {
        if (!isCanonicalUuid(invitationId)) {
            problems.add("invitationId: Debe ser un UUID válido");
        }
        var typeErrors = new ArrayList<String>();
        var body = new AcceptInvitationBody(text(json, "token", typeErrors));
        problems.addAll(typeErrors.stream().map(field -> field + ": Debe ser texto").toList());

        var errors = new ValidationErrors();
        errors.validate(validator, body, typeErrors.toArray(String[]::new));
        if (errors.hasErrors()) {
            problems.add(errors.details());
        }
        json.keySet().stream()
            .filter(name -> !AcceptInvitationBody.ALLOWED_PROPERTIES.contains(name))
            .sorted()
            .map(name -> truncate(name) + ": campo no permitido")
            .forEach(problems::add);
        return body;
    }

    private static String text(Map<String, Object> json, String field, List<String> typeErrors) {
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
        } catch (IllegalArgumentException e) {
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
                .withDescription("Respuesta de Company Service no reconocida").asRuntimeException();
        };
    }

    /** Reutiliza los mapeos explícitos de rol y estado de invitación de {@link CompanyInvitationGatewayController}. */
    static AcceptedInvitationBody toBody(AcceptInvitationResponse response) {
        return new AcceptedInvitationBody(
            response.getInvitationId(),
            response.getMembershipId(),
            response.getCompanyId(),
            response.getUserId(),
            CompanyInvitationGatewayController.toRest(response.getRole()),
            toRest(response.getMembershipStatus()),
            CompanyInvitationGatewayController.toRest(response.getInvitationStatus()),
            response.hasAcceptedAt() ? toInstant(response.getAcceptedAt()) : null);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /** Todas las respuestas de esta operación son {@code no-store}: la solicitud transporta un secreto. */
    private static ResponseEntity<ApiResponse<?>> error(int status, String message, Object details) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(ApiResponse.error(message, details));
    }
}
