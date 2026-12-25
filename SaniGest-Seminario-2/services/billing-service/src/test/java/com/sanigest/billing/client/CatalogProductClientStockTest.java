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
}
