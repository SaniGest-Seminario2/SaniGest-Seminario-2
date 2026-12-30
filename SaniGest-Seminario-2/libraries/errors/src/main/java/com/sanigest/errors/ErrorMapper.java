package com.sanigest.errors;

import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;

/** Translates shared errors at gRPC and HTTP boundaries. */
public final class ErrorMapper {
    private ErrorMapper() {}

    public record HttpError(int status, String message, Object details) {}

    public static StatusRuntimeException toGrpc(Throwable error) {
        if (error instanceof StatusRuntimeException e) return e;
        if (error instanceof StatusException e) return e.getStatus().asRuntimeException(e.getTrailers());
        if (error instanceof ServiceException e) {
            Status status = Status.fromCode(Status.Code.valueOf(e.getCode().name()));
            return status.withDescription(e.getCode() == ErrorCode.INTERNAL ? "Error interno del servidor" : e.getMessage()).asRuntimeException();
        }
        if (error instanceof IllegalArgumentException) return Status.INVALID_ARGUMENT.withDescription(error.getMessage()).asRuntimeException();
        return Status.INTERNAL.withDescription("Error interno del servidor").withCause(error).asRuntimeException();
    }

    public static HttpError toHttp(Status status) {
        return switch (status.getCode()) {
            case INVALID_ARGUMENT -> new HttpError(400, "Error de validación", status.getDescription());
            case UNAUTHENTICATED -> new HttpError(401, "Se requiere autenticación", null);
            case PERMISSION_DENIED -> new HttpError(403, "No se pudo procesar la solicitud", null);
            case NOT_FOUND -> new HttpError(404, "No se pudo procesar la solicitud", null);
            case ALREADY_EXISTS -> new HttpError(409, "No se pudo procesar la solicitud", null);
            case DEADLINE_EXCEEDED -> new HttpError(504, "No se pudo procesar la solicitud", null);
            case UNAVAILABLE -> new HttpError(503, "No se pudo procesar la solicitud", null);
            // The service's message describes the limit (without sensitive data) so that the client knows to wait.
            case RESOURCE_EXHAUSTED -> new HttpError(429, "Demasiadas solicitudes", status.getDescription());
            default -> new HttpError(500, "No se pudo procesar la solicitud", null);
        };
    }
}
