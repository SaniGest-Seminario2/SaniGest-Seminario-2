package com.sanigest.company.utils.text;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EmailNormalizerTest {

    @ParameterizedTest
    @CsvSource({
        "persona@example.com, persona@example.com",
        "'  Persona@Example.COM  ', persona@example.com",
        "Juan.Perez+Ventas@Gmail.com, juan.perez+ventas@gmail.com",
        "'\tINFO@EMPRESA.COM.DO\n', info@empresa.com.do"
    })
    void trimsAndLowercasesKeepingDotsAndPlusSuffix(String input, String expected) {
        assertEquals(expected, EmailNormalizer.normalize(input));
    }

    @Test
    void usesRootLocaleIndependentOfDefaultLocale() {
        var previous = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"));
            assertEquals("info@example.com", EmailNormalizer.normalize("INFO@EXAMPLE.COM"));
        } finally {
            java.util.Locale.setDefault(previous);
        }
    }

    @Test
    void acceptsExactly254Characters() {
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(57) + ".com";
        assertEquals(254, email.length());
        assertEquals(email, EmailNormalizer.normalize(email));
    }

    @Test
    void rejectsMoreThan254Characters() {
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(58) + ".com";
        assertEquals(255, email.length());
        var exception = assertThrows(ServiceException.class, () -> EmailNormalizer.normalize(email));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
    }
}
