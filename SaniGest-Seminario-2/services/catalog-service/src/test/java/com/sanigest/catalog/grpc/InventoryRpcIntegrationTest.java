package com.sanigest.catalog.grpc;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.ProductServiceGrpc;
import com.sanigest.grpc.GrpcServer;

import io.grpc.CallOptions;
import io.grpc.ManagedChannelBuilder;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** The server has both services, and none of their operations answers without identifying who calls. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class InventoryRpcIntegrationTest {

    @Autowired private GrpcServer server;

    /** Not UNIMPLEMENTED: the server has the operation. And not without identifying who calls. */
    @Test
    void bothServicesAreServedAndProtected() {
        var channel = ManagedChannelBuilder.forAddress("localhost", server.port()).usePlaintext().build();
        try {
            for (var service : List.of(InventoryServiceGrpc.getServiceDescriptor(), ProductServiceGrpc.getServiceDescriptor())) {
                for (var method : service.getMethods()) {
                    var exception = assertThrows(StatusRuntimeException.class, () -> callEmpty(channel, method));
                    assertEquals(Status.Code.UNAUTHENTICATED, exception.getStatus().getCode(),
                        method.getFullMethodName());
                }
            }
        } finally {
            channel.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private static void callEmpty(io.grpc.Channel channel, MethodDescriptor<?, ?> method) {
        var call = (MethodDescriptor<Object, Object>) method;
        ClientCalls.blockingUnaryCall(channel, call, CallOptions.DEFAULT,
            call.parseRequest(java.io.InputStream.nullInputStream()));
    }
}
