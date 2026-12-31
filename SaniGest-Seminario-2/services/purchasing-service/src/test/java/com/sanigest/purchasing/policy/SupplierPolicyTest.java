package com.sanigest.purchasing.policy;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class SupplierPolicyTest {

    @Test
    void taxIdIsRequiredAndNormalizedToDigits() {
        for (String missing : new String[] {null, " - "}) {
            var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(cash(1, missing)));
            assertEquals("taxId: required", e.getMessage());
        }
        assertEquals(RNC, SupplierPolicy.apply(cash(1, "4-01-00755-1")).taxId());
        assertEquals(CEDULA, SupplierPolicy.apply(cash(1, "001-1391820-5")).taxId());
    }

    @Test
    void rejectsWrongCheckDigit() {
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(cash(1, "401007552")));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("taxId: invalidTaxId", e.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = SupplierPaymentTerm.class, names = {"CREDIT", "BOTH"})
    void creditAndBothRequireAnAllowedTerm(SupplierPaymentTerm term) {
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, RNC, term, null)));
        assertEquals("creditTermDays: requiredCreditTerm", e.getMessage());

        e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, RNC, term, 45)));
        assertEquals("creditTermDays: creditTermInvalid", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {15, 30, 60, 90})
    void acceptsEveryCreditTerm(int days) {
        assertEquals(days, SupplierPolicy.apply(command(1, RNC, SupplierPaymentTerm.CREDIT, days)).creditTermDays());
    }

    @Test
    void cashDoesNotAllowACreditTerm() {
        var e = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, RNC, SupplierPaymentTerm.CASH, 30)));
        assertEquals("creditTermDays: creditTermNotAllowed", e.getMessage());
    }

    @Test
    void creditRequiresAPhoneOrAnEmail() {
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CREDIT, 30, null, null)));
        assertEquals("phone: contactRequiredForCredit", e.getMessage());
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CREDIT, 30, "809-555-1234", null)));
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.BOTH, 30, null, "a@sol.do")));
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CASH, null, null, null)));
    }

    @Test
    void categoryIsRequired() {
        var c = cash(1, RNC);
        var e = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(new CreateSupplierCommand(c.companyId(),
            c.name(), RNC, null, null, null, null, c.supplyType(), null, c.paymentTerm(), null, c.status(), null)));
        assertEquals("category: required", e.getMessage());
    }

    private static CreateSupplierCommand contact(SupplierPaymentTerm term, Integer days, String phone, String email) {
        var c = command(1, RNC, term, days);
        return new CreateSupplierCommand(c.companyId(), c.name(), RNC, null, phone, email, null, c.supplyType(),
            c.category(), term, days, c.status(), null);
    }

    @Test
    void reportsAllErrorsTogether() {
        var e = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, "123", SupplierPaymentTerm.BOTH, null)));
        assertEquals("taxId: invalidTaxId; creditTermDays: requiredCreditTerm", e.getMessage());
    }
}
