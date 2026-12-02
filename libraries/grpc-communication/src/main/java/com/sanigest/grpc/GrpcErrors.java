package com.sanigest.grpc;

import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;

/** Converts explicitly classified failures to gRPC status without exposing internal errors. */
public final class GrpcErrors {
    private GrpcErrors() {}

    public static StatusRuntimeException toStatus(Throwable error) {
        if (error instanceof StatusRuntimeException e) return e;
        if (error instanceof StatusException e) return e.getStatus().asRuntimeException(e.getTrailers());
        if (error instanceof IllegalArgumentException) return Status.INVALID_ARGUMENT.withDescription(error.getMessage()).asRuntimeException();
        return Status.INTERNAL.withDescription("Internal server error").withCause(error).asRuntimeException();
    }
}
