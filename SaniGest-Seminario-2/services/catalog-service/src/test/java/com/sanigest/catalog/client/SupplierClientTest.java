package com.sanigest.catalog.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.purchasing.SupplierServiceClient;

import io.grpc.Status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Assigning a supplier is fail-closed; showing its name is optional. */
class SupplierClientTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID SUPPLIER = UUID.fromString("2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b");

    private final SupplierServiceClient purchasing = mock(SupplierServiceClient.class);
    private final SupplierClient client = new SupplierClient(purchasing);

    @Test
    void asksForTheSupplierOfTheSameCompany() {
        var request = GetSupplierRequest.newBuilder().setCompanyId(10).setSupplierId(SUPPLIER.toString()).build();
        when(purchasing.getSupplier(request, TOKEN))
            .thenReturn(SupplierResponse.newBuilder().setName("Distribuidora Sol").build());
        assertEquals("Distribuidora Sol", client.requireName(10, SUPPLIER, TOKEN));
        assertEquals("Distribuidora Sol", client.findName(10, SUPPLIER, TOKEN));
    }

    @Test
    void unknownSupplierIsAFieldError() {
        fail(Status.NOT_FOUND);
        var exception = assertThrows(ServiceException.class, () -> client.requireName(10, SUPPLIER, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("mainSupplierId: supplierNotFound", exception.getMessage());
    }

    @Test
    void assigningFailsClosedButReadingDoesNot() {
        fail(Status.UNAVAILABLE);
        assertEquals(ErrorCode.UNAVAILABLE,
            assertThrows(ServiceException.class, () -> client.requireName(10, SUPPLIER, TOKEN)).getCode());
        assertNull(client.findName(10, SUPPLIER, TOKEN));

        fail(Status.PERMISSION_DENIED);
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> client.requireName(10, SUPPLIER, TOKEN)).getCode());
        assertNull(client.findName(10, SUPPLIER, TOKEN));
    }

    private void fail(Status status) {
        when(purchasing.getSupplier(any(), eq(TOKEN))).thenThrow(status.asRuntimeException());
    }
}
