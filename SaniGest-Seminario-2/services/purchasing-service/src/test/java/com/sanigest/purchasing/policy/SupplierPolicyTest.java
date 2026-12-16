package com.sanigest.purchasing.policy;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class SupplierPolicyTest {

    @Test
    void taxIdIsOptionalAndNormalizedToDigits() {
        assertNull(SupplierPolicy.apply(cash(1, null)).taxId());
        assertNull(SupplierPolicy.apply(cash(1, " - ")).taxId());
        assertEquals(RNC, SupplierPolicy.apply(cash(1, "4-01-00755-1")).taxId());
        assertEquals(CEDULA, SupplierPolicy.apply(cash(1, "001-1391820-5")).taxId());
    }

    @Test
    void rejectsWrongCheckDigit() {
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(cash(1, "401007552")));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido", e.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = SupplierPaymentTerm.class, names = {"CREDIT", "BOTH"})
    void creditAndBothRequireAnAllowedTerm(SupplierPaymentTerm term) {
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, null, term, null)));
        assertEquals("creditTermDays: Es obligatorio cuando la condición de pago es a crédito", e.getMessage());

        e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, null, term, 45)));
        assertEquals("creditTermDays: Debe ser 15, 30, 60 o 90 días", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {15, 30, 60, 90})
    void acceptsEveryCreditTerm(int days) {
        assertEquals(days, SupplierPolicy.apply(command(1, null, SupplierPaymentTerm.CREDIT, days)).creditTermDays());
    }

    @Test
    void cashDoesNotAllowACreditTerm() {
        var e = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, null, SupplierPaymentTerm.CASH, 30)));
        assertEquals("creditTermDays: No aplica cuando la condición de pago es de contado", e.getMessage());
    }

    @Test
    void reportsAllErrorsTogether() {
        var e = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, "123", SupplierPaymentTerm.BOTH, null)));
        assertEquals("taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido; "
            + "creditTermDays: Es obligatorio cuando la condición de pago es a crédito", e.getMessage());
    }
}
