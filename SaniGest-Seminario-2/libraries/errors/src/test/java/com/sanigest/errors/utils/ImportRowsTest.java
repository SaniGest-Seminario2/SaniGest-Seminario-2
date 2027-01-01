package com.sanigest.errors.utils;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class ImportRowsTest {

    private static Integer parse(String value) {
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException exception) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "a: Mal; b: Peor");
        }
    }

    @Test
    void convertsEveryRowInOrder() {
        assertEquals(List.of(1, 2), ImportRows.map(List.of("1", "2"), ImportRowsTest::parse));
    }

    @Test
    void reportsEveryFieldOfEveryInvalidRowWithItsPosition() {
        var exception = assertThrows(ServiceException.class,
            () -> ImportRows.map(List.of("x", "1", "y"), ImportRowsTest::parse));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("rows[0].a: Mal; rows[0].b: Peor; rows[2].a: Mal; rows[2].b: Peor", exception.getMessage());
    }

    @Test
    void detailsStayWithinTheMetadataLimit() {
        var exception = assertThrows(ServiceException.class,
            () -> ImportRows.map(Collections.nCopies(ImportRows.MAX, "x"), ImportRowsTest::parse));
        assertTrue(exception.getMessage().length() < 1100);
    }

    @Test
    void rejectsAnEmptyOrOversizedBatch() {
        assertThrows(ServiceException.class, () -> ImportRows.map(List.<String>of(), ImportRowsTest::parse));
        assertThrows(ServiceException.class,
            () -> ImportRows.map(Collections.nCopies(ImportRows.MAX + 1, "1"), ImportRowsTest::parse));
    }

    @Test
    void otherErrorsAreNotRowErrors() {
        var denied = new ServiceException(ErrorCode.PERMISSION_DENIED, "No");
        assertSame(denied, assertThrows(ServiceException.class,
            () -> ImportRows.map(List.of("1"), row -> { throw denied; })));
    }
}
