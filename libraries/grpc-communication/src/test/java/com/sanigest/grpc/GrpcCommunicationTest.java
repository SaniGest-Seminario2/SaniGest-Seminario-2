package com.sanigest.grpc;

import static org.junit.jupiter.api.Assertions.*;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import org.junit.jupiter.api.Test;

class GrpcCommunicationTest {
    @Test void serverAndClientCanStartAndClose() throws Exception {
        try (var server = new GrpcServer(0, InsecureServerCredentials.create(), new io.grpc.BindableService[0])) {
            server.start();
            try (var client = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
                assertTrue(server.port() > 0);
                assertFalse(client.managedChannel().isShutdown());
            }
        }
    }

    @Test void mapsErrorsWithoutLeakingInternalDetails() {
        var invalid = GrpcErrors.toStatus(new IllegalArgumentException("invalid input"));
        assertEquals(Status.Code.INVALID_ARGUMENT, invalid.getStatus().getCode());
        assertEquals("invalid input", invalid.getStatus().getDescription());
        var internal = GrpcErrors.toStatus(new RuntimeException("private details"));
        assertEquals(Status.Code.INTERNAL, internal.getStatus().getCode());
        assertEquals("Error interno del servidor", internal.getStatus().getDescription());
        var explicit = Status.NOT_FOUND.withDescription("missing").asRuntimeException();
        assertSame(explicit, GrpcErrors.toStatus(explicit));
    }

    @Test void validatesConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new GrpcServer(-1, InsecureServerCredentials.create(), new io.grpc.BindableService[0]));
        assertThrows(IllegalArgumentException.class, () -> new GrpcClient(" ", InsecureChannelCredentials.create()));
    }
}
