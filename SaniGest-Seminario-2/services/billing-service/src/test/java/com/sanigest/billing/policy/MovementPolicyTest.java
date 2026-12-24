package com.sanigest.billing.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.enums.MovementAccount;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class MovementPolicyTest {

    private static final LocalDate DATE = LocalDate.parse("2026-12-23");

    private static RegisterMovementCommand income(String category, PaymentMethod method, String reference,
            MovementAccount destination, String amount) {
        return new RegisterMovementCommand(10, MovementType.INCOME, DATE, category, "Aporte", method,
            MovementAccount.BANCO_POPULAR, destination, "Luisa Gómez", reference, new BigDecimal(amount), null,
            UUID.randomUUID());
    }

    private static RegisterMovementCommand transfer(String category, PaymentMethod method, String party,
            MovementAccount destination) {
        return new RegisterMovementCommand(10, MovementType.INTERNAL_TRANSFER, DATE, category, "Reposición", method,
            MovementAccount.GENERAL_CASH, destination, party, null, new BigDecimal("50.00"), null, UUID.randomUUID());
    }

    private static boolean valid(RegisterMovementCommand command) {
        var errors = new ValidationErrors();
        MovementPolicy.validate(command, errors);
        return !errors.hasErrors();
    }

    @Test
    void acceptsEachType() {
        assertTrue(valid(income("Aportación de socios", PaymentMethod.TRANSFER, "TRX-1", null, "500.00")));
        assertTrue(valid(transfer(null, null, null, MovementAccount.PETTY_CASH)));
    }

    @Test
    void incomeNeedsItsOwnCategoryMethodAndReference() {
        assertFalse(valid(income("Retiro de socios", PaymentMethod.CASH, null, null, "500.00")));
        assertFalse(valid(income(null, PaymentMethod.CASH, null, null, "500.00")));
        assertFalse(valid(income("Otros ingresos", null, null, null, "500.00")));
        assertFalse(valid(income("Otros ingresos", PaymentMethod.CHECK, null, null, "500.00")));
        assertFalse(valid(income("Otros ingresos", PaymentMethod.CASH, null, MovementAccount.PETTY_CASH, "500.00")));
    }

    @Test
    void transferNeedsAnotherAccountAndNothingElse() {
        assertFalse(valid(transfer(null, null, null, null)));
        assertFalse(valid(transfer(null, null, null, MovementAccount.GENERAL_CASH)));
        assertFalse(valid(transfer("Otros ingresos", null, null, MovementAccount.PETTY_CASH)));
        assertFalse(valid(transfer(null, PaymentMethod.CASH, null, MovementAccount.PETTY_CASH)));
        assertFalse(valid(transfer(null, null, "Luisa", MovementAccount.PETTY_CASH)));
    }

    @Test
    void amountIsPositiveWithTwoDecimalsAndBounded() {
        for (String amount : new String[] {"0.00", "-1.00", "1.001", InvoicePolicy.MAX_AMOUNT.toPlainString()}) {
            assertFalse(valid(income("Otros ingresos", PaymentMethod.CASH, null, null, amount)), amount);
        }
    }
}
