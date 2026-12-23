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
}
