package com.sanigest.errors.mappers;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;

/** Translates shared errors at gRPC and HTTP boundaries. */
public final class ErrorMapper {
    private ErrorMapper() {}

    public record HttpError(int status, String message, Object details) {}

    public static StatusRuntimeException toGrpc(Throwable error) {
        if (error instanceof StatusRuntimeException exception) return exception;
        if (error instanceof StatusException exception) return exception.getStatus()
            .asRuntimeException(exception.getTrailers());
        if (error instanceof ServiceException exception) {
            Status status = Status.fromCode(Status.Code.valueOf(exception.getCode().name()));
            return status.withDescription(exception.getCode() == ErrorCode.INTERNAL ? "Internal server error"
                : exception.getMessage()).asRuntimeException();
        }
        if (error instanceof IllegalArgumentException) return Status.INVALID_ARGUMENT.withDescription(error.getMessage()).asRuntimeException();
        return Status.INTERNAL.withDescription("Internal server error").withCause(error).asRuntimeException();
    }

    public static HttpError toHttp(Status status) {
        return switch (status.getCode()) {
            case INVALID_ARGUMENT -> new HttpError(400, "Validation error", status.getDescription());
            case UNAUTHENTICATED -> new HttpError(401, "Authentication required", null);
            case PERMISSION_DENIED -> new HttpError(403, "The request could not be processed", null);
            case NOT_FOUND -> new HttpError(404, "The request could not be processed", null);
            case ALREADY_EXISTS -> new HttpError(409, "The request could not be processed", null);
            case DEADLINE_EXCEEDED -> new HttpError(504, "The request could not be processed", null);
            case UNAVAILABLE -> new HttpError(503, "The request could not be processed", null);
            // The service's message describes the limit (without sensitive data) so that the client knows to wait.
            case RESOURCE_EXHAUSTED -> new HttpError(429, "tooManyRequests", status.getDescription());
            default -> new HttpError(500, "The request could not be processed", null);
        };
    }
}
