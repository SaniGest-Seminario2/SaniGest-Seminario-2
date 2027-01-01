package com.sanigest.validation.format;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class SerialNumbersTest {

    @Test
    void theyAreWrittenInUppercaseAndKeepTheirOrder() {
        var errors = new ValidationErrors();
        assertEquals(List.of("SN-2", "5CD 1/A"), SerialNumbers.parse(List.of(" sn-2 ", "5cd 1/a"), "serials", errors));
        assertFalse(errors.hasErrors());
    }

    @Test
    void repeatedOnesAndThoseThatCannotBeWrittenAreRejected() {
        assertEquals("serials: serialRepeated(serial=A1)", problems(List.of("a1", "A1")));
        for (String invalid : List.of("", "A,B", "A|B", "A(1)", "Á1", "A\tB", "A".repeat(61))) {
            assertEquals("serials: invalidSerial", problems(List.of(invalid)), invalid);
        }
        assertEquals("", problems(List.of("A".repeat(60))));
        assertEquals("serials: listUpTo(max=500)", problems(Collections.nCopies(501, "A")));
    }

    @Test
    void thereIsOneForEachUnit() {
        assertEquals("", match("2.0000", "A", "B"));
        assertEquals("lines[0].serials: serialsMustMatch(quantity=3)", match("3", "A", "B"));
        assertEquals("lines[0].quantity: mustBeInteger", match("1.5", "A", "B"));
        var errors = new ValidationErrors();
        SerialNumbers.requireIn(List.of("A", "B"), List.of("A", "C"), "lines[0].", errors);
        assertEquals("lines[0].serials: serialNotInDocument(serial=C)", errors.details());
    }

    private static String problems(List<String> serials) {
        var errors = new ValidationErrors();
        SerialNumbers.parse(serials, "serials", errors);
        return errors.details();
    }

    private static String match(String quantity, String... serials) {
        var errors = new ValidationErrors();
        SerialNumbers.requireOnePerUnit(new BigDecimal(quantity), List.of(serials), "lines[0].", errors);
        return errors.details();
    }
}
