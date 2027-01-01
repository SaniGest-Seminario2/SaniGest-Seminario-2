package com.sanigest.catalog.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import io.grpc.Status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class ProductUsageClientTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID PRODUCT = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");

    private final com.sanigest.grpc.billing.ProductUsageServiceClient sales = mock(com.sanigest.grpc.billing.ProductUsageServiceClient.class);
    private final com.sanigest.grpc.purchasing.ProductUsageServiceClient purchases =
        mock(com.sanigest.grpc.purchasing.ProductUsageServiceClient.class);
    private final ProductUsageClient client = new ProductUsageClient(sales, purchases);

    @Test
    void aSaleOrAPurchaseIsEnough() {
        assertFalse(client.isInUse(10, PRODUCT, TOKEN));
        when(purchases.isInUse(com.sanigest.contract.purchasing.v1.CheckProductUsageRequest.newBuilder().setCompanyId(10)
            .setProductId(PRODUCT.toString()).build(), TOKEN)).thenReturn(true);
        assertTrue(client.isInUse(10, PRODUCT, TOKEN));
        reset(purchases);
        when(sales.isInUse(com.sanigest.contract.billing.v1.CheckProductUsageRequest.newBuilder().setCompanyId(10)
            .setProductId(PRODUCT.toString()).build(), TOKEN)).thenReturn(true);
        assertTrue(client.isInUse(10, PRODUCT, TOKEN));
    }

    @Test
    void withoutAnAnswerItFails() {
        when(purchases.isInUse(any(), eq(TOKEN))).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        assertEquals(ErrorCode.UNAVAILABLE,
            assertThrows(ServiceException.class, () -> client.isInUse(10, PRODUCT, TOKEN)).getCode());
    }
}
