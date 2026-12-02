package com.sanigest.grpc;

import com.sanigest.errors.ErrorMapper;
import io.grpc.StatusRuntimeException;

/** Compatibility facade for the shared error mapper. */
public final class GrpcErrors {
    private GrpcErrors() {}
    public static StatusRuntimeException toStatus(Throwable error) { return ErrorMapper.toGrpc(error); }
}
