package com.sanigest.billing.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.dtos.command.RegisterCollectionCommand.Tender;
import com.sanigest.billing.enums.type.PaymentMethod;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class CashPolicyTest {

    private static Tender tender(PaymentMethod method, String amount) {
        return new Tender(method, null, new BigDecimal(amount), null);
    }

    private static List<BigDecimal> amounts(String... values) {
        return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void changeComesOutOfCashTendersLastToFirst() {
        var split = CashPolicy.split(new BigDecimal("1000.00"), List.of(
            tender(PaymentMethod.CASH, "300.00"), tender(PaymentMethod.CARD, "500.00"),
            tender(PaymentMethod.CASH, "250.00")));

        assertEquals(new BigDecimal("1050.00"), split.received());
        assertEquals(new BigDecimal("550.00"), split.cash());
        assertEquals(new BigDecimal("1000.00"), split.applied());
        assertEquals(new BigDecimal("50.00"), split.change());
        assertEquals(new BigDecimal("500.00"), split.others());
        assertEquals(amounts("300.00", "500.00", "200.00"), split.appliedByTender());
        assertFalse(split.excessOverCash());
    }

    @Test
    void partialPaymentHasNoChange() {
        var split = CashPolicy.split(new BigDecimal("1000.00"), List.of(tender(PaymentMethod.TRANSFER, "400.00")));

        assertEquals(new BigDecimal("400.00"), split.applied());
        assertEquals(0, split.change().signum());
        assertEquals(amounts("400.00"), split.appliedByTender());
    }

    @Test
    void excessPaidWithoutCashIsRejected() {
        var split = CashPolicy.split(new BigDecimal("100.00"), List.of(
            tender(PaymentMethod.CASH, "20.00"), tender(PaymentMethod.CARD, "150.00")));

        assertTrue(split.excessOverCash());
    }
}
