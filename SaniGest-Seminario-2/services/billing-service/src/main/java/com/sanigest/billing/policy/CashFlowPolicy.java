package com.sanigest.billing.policy;

import com.sanigest.billing.enums.CashFlowActivity;

import java.util.Set;

/**
 * Sección del flujo de efectivo de cada categoría de movimiento. Lo que no es la compra de un activo ni de los socios o
 * de un préstamo es operación, también una categoría desconocida.
 */
public final class CashFlowPolicy {

    /** Las de {@code SupplierPaymentMovementService} para las compras de activos y sus devoluciones. */
    static final Set<String> INVESTING = Set.of("Equipos informáticos", "Mobiliario", "Maquinaria", "Vehículos",
        "Otros activos", "Devoluciones de activos");
    /** Las de {@link MovementPolicy#CATEGORIES} que cambian la deuda o el capital. */
    static final Set<String> FINANCING = Set.of("Aportación de socios", "Préstamo recibido", "Retiro de socios",
        "Amortización de préstamo");

    private CashFlowPolicy() {}

    public static CashFlowActivity activity(String category) {
        if (INVESTING.contains(category)) return CashFlowActivity.INVESTING;
        return FINANCING.contains(category) ? CashFlowActivity.FINANCING : CashFlowActivity.OPERATING;
    }
}
