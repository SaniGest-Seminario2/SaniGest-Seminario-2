package com.sanigest.validation.format;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DominicanPhoneTest {

    @ParameterizedTest
    @ValueSource(strings = {"8095551234", "809-555-1234", "(829) 555-9876", "1 849 555 0000", "+1 (809) 555-1234",
        "+1 212 555 0100", "+34 912 345 678", "+57 (601) 555 1234"})
    void acceptsDominicanAndExplicitInternationalNumbers(String phone) {
        assertTrue(phone.matches(DominicanPhone.PATTERN), phone);
    }

    @ParameterizedTest
    @ValueSource(strings = {"555-1234", "809-555-123", "809-555-12345", "212-555-0100", "819-555-1234", "(809 555-1234",
        "912 345 678", "+1 809 555", "+34 12", "+34 123456789012345678", "+34-------", "abc"})
    void rejectsIncompleteOrAmbiguousNumbers(String phone) {
        assertFalse(phone.matches(DominicanPhone.PATTERN), phone);
    }
}
