package com.sanigest.catalog.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.InventoryServiceGrpc;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ProductServiceGrpc;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.grpc.GrpcServer;

import io.grpc.CallOptions;
import io.grpc.ManagedChannelBuilder;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** While callers move to {@code InventoryService} (INV-01), its operations answer in both services. */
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
                    var e = assertThrows(StatusRuntimeException.class, () -> callEmpty(channel, method));
                    assertEquals(Status.Code.UNAUTHENTICATED, e.getStatus().getCode(), method.getFullMethodName());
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

    @Test
    @SuppressWarnings("unchecked")
    void theOldOperationsAreAnsweredByTheInventory() {
        var inventory = mock(InventoryServiceGrpc.AsyncService.class);
        var products = new ProductGrpcService(null, null, null, inventory);
        StreamObserver<Object> observer = mock(StreamObserver.class);

        var movements = ListStockMovementsRequest.newBuilder().setCompanyId(1).build();
        products.listStockMovements(movements, (StreamObserver) observer);
        verify(inventory).listStockMovements(movements, (StreamObserver) observer);
        var adjust = AdjustStockRequest.newBuilder().setCompanyId(2).build();
        products.adjustStock(adjust, (StreamObserver) observer);
        verify(inventory).adjustStock(adjust, (StreamObserver) observer);
        var reserve = ReserveStockRequest.newBuilder().setCompanyId(3).build();
        products.reserveStock(reserve, (StreamObserver) observer);
        verify(inventory).reserveStock(reserve, (StreamObserver) observer);
        var release = ReleaseStockRequest.newBuilder().setCompanyId(4).build();
        products.releaseStock(release, (StreamObserver) observer);
        verify(inventory).releaseStock(release, (StreamObserver) observer);
        verifyNoMoreInteractions(inventory);
    }
}
