package com.sanigest.billing.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class MovementPolicyTest {

    private static final LocalDate DATE = LocalDate.parse("2026-12-23");

    private static final UUID GENERAL_CASH = UUID.randomUUID();
    private static final UUID PETTY_CASH = UUID.randomUUID();

    private static RegisterMovementCommand income(MovementCategory category, PaymentMethod method, String reference,
            UUID destination, String amount) {
        return new RegisterMovementCommand(10, MovementType.INCOME, DATE, category, "Aporte", method,
            GENERAL_CASH, destination, "Luisa Gómez", reference, new BigDecimal(amount), null,
            UUID.randomUUID());
    }

    private static RegisterMovementCommand transfer(MovementCategory category, PaymentMethod method, String party,
            UUID destination) {
        return new RegisterMovementCommand(10, MovementType.INTERNAL_TRANSFER, DATE, category, "Reposición", method,
            GENERAL_CASH, destination, party, null, new BigDecimal("50.00"), null, UUID.randomUUID());
    }

    private static boolean valid(RegisterMovementCommand command) {
        var errors = new ValidationErrors();
        MovementPolicy.validate(command, errors);
        return !errors.hasErrors();
    }

    @Test
    void acceptsEachType() {
        assertTrue(valid(income(MovementCategory.OWNER_CONTRIBUTION, PaymentMethod.TRANSFER, "TRX-1", null, "500.00")));
        assertTrue(valid(transfer(null, null, null, PETTY_CASH)));
    }

    @Test
    void incomeNeedsItsOwnCategoryMethodAndReference() {
        assertFalse(valid(income(MovementCategory.OWNER_WITHDRAWAL, PaymentMethod.CASH, null, null, "500.00")));
        assertFalse(valid(income(null, PaymentMethod.CASH, null, null, "500.00")));
        assertFalse(valid(income(MovementCategory.OTHER_INCOME, null, null, null, "500.00")));
        assertFalse(valid(income(MovementCategory.OTHER_INCOME, PaymentMethod.CHECK, null, null, "500.00")));
        assertFalse(valid(income(MovementCategory.OTHER_INCOME, PaymentMethod.CASH, null, PETTY_CASH, "500.00")));
    }

    @Test
    void transferNeedsAnotherAccountAndNothingElse() {
        assertFalse(valid(transfer(null, null, null, null)));
        assertFalse(valid(transfer(null, null, null, GENERAL_CASH)));
        assertFalse(valid(transfer(MovementCategory.OTHER_INCOME, null, null, PETTY_CASH)));
        assertFalse(valid(transfer(null, PaymentMethod.CASH, null, PETTY_CASH)));
        assertFalse(valid(transfer(null, null, "Luisa", PETTY_CASH)));
    }

    @Test
    void amountIsPositiveWithTwoDecimalsAndBounded() {
        for (String amount : new String[] {"0.00", "-1.00", "1.001", InvoicePolicy.MAX_AMOUNT.toPlainString()}) {
            assertFalse(valid(income(MovementCategory.OTHER_INCOME, PaymentMethod.CASH, null, null, amount)), amount);
        }
    }
}
