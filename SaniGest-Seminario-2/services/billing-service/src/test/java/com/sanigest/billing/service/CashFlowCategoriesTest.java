package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.billing.enums.CashFlowActivity;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.policy.CashFlowPolicy;
import com.sanigest.billing.policy.MovementPolicy;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Las categorías se guardan como texto: si una etiqueta cambia o se agrega otra, esto obliga a clasificarla. */
class CashFlowCategoriesTest {

    private static List<String> of(CashFlowActivity activity, Stream<String> categories) {
        return categories.filter(c -> CashFlowPolicy.activity(c) == activity).sorted().toList();
    }

    @Test
    void everyAssetIsInvestingAndNoExpenseIs() {
        var assets = SupplierPaymentMovementService.ASSETS.values();
        assertEquals(assets.stream().sorted().toList(), of(CashFlowActivity.INVESTING, assets.stream()));
        var expenses = SupplierPaymentMovementService.EXPENSES.values();
        assertEquals(expenses.stream().sorted().toList(), of(CashFlowActivity.OPERATING, expenses.stream()));
        assertEquals(CashFlowActivity.OPERATING, CashFlowPolicy.activity(SupplierPaymentMovementService.PURCHASE));
    }

    @Test
    void partnersAndLoansAreFinancing() {
        var manual = Stream.of(MovementType.INCOME, MovementType.EXPENSE)
            .flatMap(type -> MovementPolicy.CATEGORIES.get(type).stream()).toList();
        assertEquals(List.of("Amortización de préstamo", "Aportación de socios", "Préstamo recibido",
            "Retiro de socios"), of(CashFlowActivity.FINANCING, manual.stream()));
        assertEquals(List.of("Comisiones bancarias", "Intereses bancarios", "Otros egresos", "Otros ingresos",
            "Pago de impuestos"),
            of(CashFlowActivity.OPERATING, manual.stream()));
    }
}
