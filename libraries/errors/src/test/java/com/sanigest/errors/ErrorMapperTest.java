package com.sanigest.errors;

import static org.junit.jupiter.api.Assertions.*;
import io.grpc.Status;
import org.junit.jupiter.api.Test;

class ErrorMapperTest {
    @Test void mapsClassifiedErrorsAcrossTransports() {
        var grpc = ErrorMapper.toGrpc(new ServiceException(ErrorCode.NOT_FOUND, "Company missing"));
        assertEquals(Status.Code.NOT_FOUND, grpc.getStatus().getCode());
        assertEquals(404, ErrorMapper.toHttp(grpc.getStatus()).status());
        var validation = ErrorMapper.toHttp(Status.INVALID_ARGUMENT.withDescription("name required"));
        assertEquals(400, validation.status());
        assertEquals("name required", validation.details());
    }

    @Test void hidesUnexpectedAndInternalDetails() {
        assertEquals("Error interno del servidor", ErrorMapper.toGrpc(new RuntimeException("secret")).getStatus().getDescription());
        assertEquals("Error interno del servidor", ErrorMapper.toGrpc(new ServiceException(ErrorCode.INTERNAL, "secret")).getStatus().getDescription());
        assertNull(ErrorMapper.toHttp(Status.INTERNAL.withDescription("secret")).details());
    }
}
