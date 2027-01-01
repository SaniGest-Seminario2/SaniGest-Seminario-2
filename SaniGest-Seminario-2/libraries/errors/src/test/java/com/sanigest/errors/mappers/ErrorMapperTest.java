package com.sanigest.errors.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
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
        assertEquals("Internal server error", ErrorMapper.toGrpc(new RuntimeException("secret")).getStatus().getDescription());
        assertEquals("Internal server error", ErrorMapper.toGrpc(new ServiceException(ErrorCode.INTERNAL, "secret")).getStatus().getDescription());
        assertNull(ErrorMapper.toHttp(Status.INTERNAL.withDescription("secret")).details());
    }

    @Test void everyErrorCodeHasAGrpcStatusAndRateLimitsAre429() {
        for (ErrorCode code : ErrorCode.values()) {
            assertEquals(code.name(), ErrorMapper.toGrpc(new ServiceException(code, "m")).getStatus().getCode().name());
        }
        var limited = ErrorMapper.toGrpc(new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, "Espere 60 segundos"));
        var http = ErrorMapper.toHttp(limited.getStatus());
        assertEquals(429, http.status());
        assertEquals("Espere 60 segundos", http.details());
    }
}
