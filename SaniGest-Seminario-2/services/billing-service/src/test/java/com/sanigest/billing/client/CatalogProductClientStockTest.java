package com.sanigest.billing.client;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CatalogProductClientStockTest {

    @Test
    void emptyMeansUntrackedAndNumbersAreParsed() {
        assertNull(CatalogProductClient.stock(""));
        assertNull(CatalogProductClient.stock(null));
        assertEquals(new BigDecimal("12.5000"), CatalogProductClient.stock("12.5000"));
    }

    @Test
    void unparsableStockFailsClosed() {
        var e = assertThrows(ServiceException.class, () -> CatalogProductClient.stock("n/a"));
        assertEquals(ErrorCode.INTERNAL, e.getCode());
    }

    @Test
    void priceIsParsedAndMissingOrInvalidPriceFailsClosed() {
        assertEquals(new BigDecimal("1250.00"), CatalogProductClient.price(" 1250.00 "));
        for (String bad : new String[] {"", null, "gratis", "-1"}) {
            var e = assertThrows(ServiceException.class, () -> CatalogProductClient.price(bad));
            assertEquals(ErrorCode.INTERNAL, e.getCode());
        }
    }

    /** The user reads the problem of the warehouse; any other failure stays hidden. */
    @Test
    void onlyTheProblemOfTheWarehouseIsPassedOn() {
        var inventory = org.mockito.Mockito.mock(com.sanigest.grpc.catalog.InventoryServiceClient.class);
        var client = new CatalogProductClient(
            org.mockito.Mockito.mock(com.sanigest.grpc.catalog.ProductServiceClient.class), inventory);
        var id = java.util.UUID.randomUUID();
        org.mockito.Mockito.when(inventory.getWarehouse(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
            .thenThrow(io.grpc.Status.INVALID_ARGUMENT.withDescription("warehouseId: x").asRuntimeException())
            .thenThrow(io.grpc.Status.INVALID_ARGUMENT.withDescription("companyId: x").asRuntimeException());

        var problem = assertThrows(ServiceException.class, () -> client.warehouse(10, id, "Bearer t"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, problem.getCode());
        assertEquals("warehouseId: x", problem.getMessage());
        var other = assertThrows(ServiceException.class, () -> client.warehouse(10, id, "Bearer t"));
        assertEquals(ErrorCode.INTERNAL, other.getCode());
    }
}
