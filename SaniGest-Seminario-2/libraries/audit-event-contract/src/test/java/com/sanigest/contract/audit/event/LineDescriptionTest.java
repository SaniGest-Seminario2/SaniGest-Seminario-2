package com.sanigest.contract.audit.event;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class LineDescriptionTest {

    @Test
    void tellsEverythingTheLineHas() {
        var line = new LineDescription("Silla").quantity(new BigDecimal("10.0000"), new BigDecimal("5000.00"))
            .originalPrice(new BigDecimal("5500.00"))
            .discount(new BigDecimal("5.00")).itbis(new BigDecimal("18.00")).lot("L-204").serials(List.of("S1", "S2"));
        assertEquals("Silla | 10 x 5000.00 | =5500.00 | -5% | +18% | L-204 | S1, S2", line.toString());
    }

    @Test
    void leavesOutWhatItDoesNotHave() {
        var line = new LineDescription("Silla").quantity(new BigDecimal("2.5000")).originalPrice(null).discount(new BigDecimal("0.00")).itbis(null)
            .lot("").lot(null).serials(List.of());
        assertEquals("Silla | 2.5", line.toString());
    }
}
