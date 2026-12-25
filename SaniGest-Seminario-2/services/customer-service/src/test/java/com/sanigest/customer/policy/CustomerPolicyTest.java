package com.sanigest.customer.policy;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.enums.CustomerCategory;
import com.sanigest.customer.enums.CustomerStatus;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.FiscalReceiptType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
        var e = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(
            command(1, CustomerType.LEGAL_ENTITY, CEDULA, FiscalReceiptType.FINAL_CONSUMER)));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("taxId: Debe ser un RNC válido (9 dígitos)", e.getMessage());
    }

    @Test
    void rejectsWrongCheckDigit() {
        var e = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(individual(1, "00113918206")));
        assertEquals("taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido", e.getMessage());
    }

    @Test
    void creditRequiresAPhoneOrAnEmailAndCashDoesNot() {
        for (var term : new PaymentTerm[] {PaymentTerm.CREDIT, PaymentTerm.BOTH}) {
            var e = assertThrows(ServiceException.class, () -> CustomerPolicy.apply(contact(term, null, null)));
            assertEquals("primaryPhone: Con crédito, indica un teléfono o un correo", e.getMessage());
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
        var e = assertThrows(ServiceException.class,
            () -> CustomerPolicy.apply(command(1, CustomerType.LEGAL_ENTITY, null, receipt)));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("taxId: Es obligatorio para el comprobante " + receipt.series(), e.getMessage());
    }
}
