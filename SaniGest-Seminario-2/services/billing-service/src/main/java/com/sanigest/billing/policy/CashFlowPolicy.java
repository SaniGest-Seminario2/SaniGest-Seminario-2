package com.sanigest.billing.policy;

import com.sanigest.billing.enums.CashFlowActivity;

import java.util.Set;

/**
 * Cash flow section of each movement category. What is not the purchase of an asset, nor from the partners or a loan,
 * is operating, an unknown category included.
 */
public final class CashFlowPolicy {

    /** Those of {@code SupplierPaymentMovementService} for asset purchases and their refunds. */
    static final Set<String> INVESTING = Set.of("Equipos informáticos", "Mobiliario", "Maquinaria", "Vehículos",
        "Otros activos", "Devoluciones de activos");
    /** Those of {@link MovementPolicy#CATEGORIES} that change the debt or the capital. */
    static final Set<String> FINANCING = Set.of("Aportación de socios", "Préstamo recibido", "Retiro de socios",
        "Amortización de préstamo");

    private CashFlowPolicy() {}

    public static CashFlowActivity activity(String category) {
        if (INVESTING.contains(category)) return CashFlowActivity.INVESTING;
        return FINANCING.contains(category) ? CashFlowActivity.FINANCING : CashFlowActivity.OPERATING;
    }
}
