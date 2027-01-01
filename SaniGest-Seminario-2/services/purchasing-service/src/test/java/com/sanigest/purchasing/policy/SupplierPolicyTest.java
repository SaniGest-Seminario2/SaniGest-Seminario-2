package com.sanigest.purchasing.policy;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class SupplierPolicyTest {

    @Test
    void taxIdIsRequiredAndNormalizedToDigits() {
        for (String missing : new String[] {null, " - "}) {
            var exception = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(cash(1, missing)));
            assertEquals("taxId: required", exception.getMessage());
        }
        assertEquals(RNC, SupplierPolicy.apply(cash(1, "4-01-00755-1")).taxId());
        assertEquals(CEDULA, SupplierPolicy.apply(cash(1, "001-1391820-5")).taxId());
    }

    @Test
    void rejectsWrongCheckDigit() {
        var exception = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(cash(1, "401007552")));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("taxId: invalidTaxId", exception.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = SupplierPaymentTerm.class, names = {"CREDIT", "BOTH"})
    void creditAndBothRequireAnAllowedTerm(SupplierPaymentTerm term) {
        var exception = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, RNC, term, null)));
        assertEquals("creditTermDays: requiredCreditTerm", exception.getMessage());

        exception = assertThrows(ServiceException.class, () -> SupplierPolicy.apply(command(1, RNC, term, 45)));
        assertEquals("creditTermDays: creditTermInvalid", exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {15, 30, 60, 90})
    void acceptsEveryCreditTerm(int days) {
        assertEquals(days, SupplierPolicy.apply(command(1, RNC, SupplierPaymentTerm.CREDIT, days)).creditTermDays());
    }

    @Test
    void cashDoesNotAllowACreditTerm() {
        var exception = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, RNC, SupplierPaymentTerm.CASH, 30)));
        assertEquals("creditTermDays: creditTermNotAllowed", exception.getMessage());
    }

    @Test
    void creditRequiresAPhoneOrAnEmail() {
        var exception = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CREDIT, 30, null, null)));
        assertEquals("phone: contactRequiredForCredit", exception.getMessage());
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CREDIT, 30, "809-555-1234", null)));
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.BOTH, 30, null, "a@sol.do")));
        assertDoesNotThrow(() -> SupplierPolicy.apply(contact(SupplierPaymentTerm.CASH, null, null, null)));
    }

    @Test
    void categoryIsRequired() {
        var command = cash(1, RNC);
        var exception = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(new CreateSupplierCommand(command.companyId(),
            command.name(), RNC, null, null, null, null, command.supplyType(), null, command.paymentTerm(), null,
            command.status(), null)));
        assertEquals("category: required", exception.getMessage());
    }

    private static CreateSupplierCommand contact(SupplierPaymentTerm term, Integer days, String phone, String email) {
        var command = command(1, RNC, term, days);
        return new CreateSupplierCommand(command.companyId(), command.name(), RNC, null, phone, email, null,
            command.supplyType(),
            command.category(), term, days, command.status(), null);
    }

    @Test
    void reportsAllErrorsTogether() {
        var exception = assertThrows(ServiceException.class,
            () -> SupplierPolicy.apply(command(1, "123", SupplierPaymentTerm.BOTH, null)));
        assertEquals("taxId: invalidTaxId; creditTermDays: requiredCreditTerm", exception.getMessage());
    }
}
