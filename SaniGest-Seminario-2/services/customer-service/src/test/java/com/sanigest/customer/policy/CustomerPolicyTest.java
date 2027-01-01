package com.sanigest.customer.policy;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.CustomerType;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CustomerPolicyTest {

    @Test
    void normalizesTaxIdToDigits() {
        assertEquals(CEDULA, CustomerPolicy.apply(individual(1, "001-1391820-5")).taxId());
    }

    @Test
    void individualAcceptsCedulaOrRnc() {
        assertEquals(CEDULA, CustomerPolicy.apply(individual(1, CEDULA)).taxId());
        assertEquals(RNC, CustomerPolicy.apply(individual(1, "4-01-00755-1")).taxId());
    }

    @Test
    void legalEntityOnlyAcceptsRnc() {
        assertEquals(RNC, CustomerPolicy.apply(
            command(1, CustomerType.LEGAL_ENTITY, RNC, FiscalReceiptType.TAX_CREDIT)).taxId());
        var exception = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(
            command(1, CustomerType.LEGAL_ENTITY, CEDULA, FiscalReceiptType.FINAL_CONSUMER)));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("taxId: invalidRnc", exception.getMessage());
    }

    @Test
    void rejectsWrongCheckDigit() {
        var exception = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(individual(1, "00113918206")));
        assertEquals("taxId: invalidTaxId", exception.getMessage());
    }

    @Test
    void creditRequiresAPhoneOrAnEmailAndCashDoesNot() {
        for (var term : new PaymentTerm[] {PaymentTerm.CREDIT, PaymentTerm.BOTH}) {
            var exception = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(contact(term, null, null)));
            assertEquals("primaryPhone: contactRequiredForCredit", exception.getMessage());
            assertDoesNotThrow(() -> CustomerPolicy.apply(contact(term, "809-555-1234", null)));
            assertDoesNotThrow(() -> CustomerPolicy.apply(contact(term, null, "juan@example.com")));
        }
        assertDoesNotThrow(() -> CustomerPolicy.apply(contact(PaymentTerm.CASH, null, null)));
    }

    private static CreateCustomerCommand contact(PaymentTerm term, String phone, String email) {
        return new CreateCustomerCommand(1, CustomerType.INDIVIDUAL, "Juan Pérez", null, phone, email, null, null, null,
            null, CreateCustomerCommand.DEFAULT_COUNTRY, FiscalReceiptType.FINAL_CONSUMER, term,
            CustomerCategory.REGULAR, CustomerStatus.ACTIVE, null);
    }

    @Test
    void finalConsumerDoesNotRequireTaxId() {
        assertNull(CustomerPolicy.apply(individual(1, " - ")).taxId());
    }

    @ParameterizedTest
    @EnumSource(value = FiscalReceiptType.class, names = {"TAX_CREDIT", "SPECIAL_REGIME", "GOVERNMENTAL"})
    void identifiedReceiptsRequireTaxId(FiscalReceiptType receipt) {
        var exception = assertThrows(ServiceException.class,
            () -> CustomerPolicy.apply(command(1, CustomerType.LEGAL_ENTITY, null, receipt)));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("taxId: requiredForSeries(series=" + receipt.series() + ")", exception.getMessage());
    }
}
