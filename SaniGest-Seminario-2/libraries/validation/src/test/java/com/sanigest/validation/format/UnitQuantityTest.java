package com.sanigest.validation.format;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UnitQuantityTest {

    @ParameterizedTest
    @CsvSource({"2, 12, 24", "1, 1, 1", "1.5, 12, 18", "3, 2.204623, 6.6139", "0.5, 0.0001, 0.0001", "0.0001, 0.1, 0.0000",
        // A part of a box that cannot be written exactly.
        "0.0833, 12, 1", "0.9167, 12, 11", "0.3333, 24, 8",
        // One that can.
        "0.999, 12, 11.988", "1.0001, 1, 1.0001"})
    void aQuantityIsCountedInTheProductsOwnUnit(String quantity, String factor, String expected) {
        assertEquals(0, UnitQuantity.toOwnUnit(new BigDecimal(quantity), new BigDecimal(factor)).compareTo(new BigDecimal(expected)));
    }

    @Test
    void whatIsLeftIsNeverRoundedUp() {
        assertEquals(new BigDecimal("1.6666"), UnitQuantity.fromOwnUnit(new BigDecimal("20"), new BigDecimal("12")));
        assertEquals(new BigDecimal("20.0000"), UnitQuantity.fromOwnUnit(new BigDecimal("20"), BigDecimal.ONE));
    }
}
