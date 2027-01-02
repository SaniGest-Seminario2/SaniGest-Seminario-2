package com.sanigest.billing.client;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CatalogProductClientStockTest {

    @Test
    void emptyMeansUntrackedAndNumbersAreParsed() {
        assertNull(CatalogProductClient.parseStock(""));
        assertNull(CatalogProductClient.parseStock(null));
        assertEquals(new BigDecimal("12.5000"), CatalogProductClient.parseStock("12.5000"));
    }

    @Test
    void unparsableStockFailsClosed() {
        var exception = assertThrows(ServiceException.class, () -> CatalogProductClient.parseStock("n/a"));
        assertEquals(ErrorCode.INTERNAL, exception.getCode());
    }

    @Test
    void priceIsParsedAndMissingOrInvalidPriceFailsClosed() {
        assertEquals(new BigDecimal("1250.00"), CatalogProductClient.parsePrice(" 1250.00 "));
        for (String bad : new String[] {"", null, "gratis", "-1"}) {
            var exception = assertThrows(ServiceException.class, () -> CatalogProductClient.parsePrice(bad));
            assertEquals(ErrorCode.INTERNAL, exception.getCode());
        }
    }

    /** The user reads the problem of the warehouse; any other failure stays hidden. */
    @Test
    void onlyTheProblemOfTheWarehouseIsPassedOn() {
        var inventory = org.mockito.Mockito.mock(com.sanigest.grpc.catalog.InventoryServiceClient.class);
        var client = new CatalogProductClient(
            org.mockito.Mockito.mock(com.sanigest.grpc.catalog.ProductServiceClient.class), inventory,
            org.mockito.Mockito.mock(com.sanigest.grpc.catalog.PriceListServiceClient.class));
        var id = java.util.UUID.randomUUID();
        org.mockito.Mockito.when(inventory.getWarehouse(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
            .thenThrow(io.grpc.Status.INVALID_ARGUMENT.withDescription("warehouseId: x").asRuntimeException())
            .thenThrow(io.grpc.Status.INVALID_ARGUMENT.withDescription("companyId: x").asRuntimeException());

        var problem = assertThrows(ServiceException.class, () -> client.requireWarehouse(10, id, "Bearer t"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, problem.getCode());
        assertEquals("warehouseId: x", problem.getMessage());
        var other = assertThrows(ServiceException.class, () -> client.requireWarehouse(10, id, "Bearer t"));
        assertEquals(ErrorCode.INTERNAL, other.getCode());
    }
}
