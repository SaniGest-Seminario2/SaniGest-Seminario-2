package com.sanigest.validation.format;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DominicanTaxIdTest {

    @Test
    void acceptsValidRncWithOrWithoutSeparators() {
        assertTrue(DominicanTaxId.isValidRnc("401007551"));
        assertTrue(DominicanTaxId.isValidRnc("4-01-00755-1"));
        assertTrue(DominicanTaxId.isValid("401007551"));
    }

    @Test
    void rejectsRncWithWrongCheckDigitOrShape() {
        assertFalse(DominicanTaxId.isValidRnc("401007552"));
        assertFalse(DominicanTaxId.isValidRnc("40100755"));
        assertFalse(DominicanTaxId.isValidRnc("40100755A"));
        assertFalse(DominicanTaxId.isValidRnc(null));
        assertFalse(DominicanTaxId.isValidRnc("   "));
    }

    @Test
    void acceptsValidCedulaWithOrWithoutSeparators() {
        assertTrue(DominicanTaxId.isValidCedula("00113918205"));
        assertTrue(DominicanTaxId.isValidCedula("001-1391820-5"));
        assertTrue(DominicanTaxId.isValid("001-1391820-5"));
    }

    @Test
    void rejectsCedulaWithWrongCheckDigitOrShape() {
        assertFalse(DominicanTaxId.isValidCedula("00113918206"));
        assertFalse(DominicanTaxId.isValidCedula("0011391820"));
        assertFalse(DominicanTaxId.isValidCedula("0011391820X"));
        assertFalse(DominicanTaxId.isValidCedula("401007551"));
    }

    @Test
    void normalizeRemovesSeparatorsAndTreatsBlankAsAbsent() {
        assertEquals("00113918205", DominicanTaxId.normalize(" 001-1391820-5 "));
        assertNull(DominicanTaxId.normalize(" - "));
        assertNull(DominicanTaxId.normalize(null));
    }
}
