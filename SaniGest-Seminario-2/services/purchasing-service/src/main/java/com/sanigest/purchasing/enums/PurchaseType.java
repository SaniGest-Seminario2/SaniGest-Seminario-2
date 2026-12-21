package com.sanigest.purchasing.enums;

/**
 * Tipo de operación. Decide los campos que se admiten y los permisos que exige: compras y activos usan
 * {@code PURCHASES_*}; gastos, {@code EXPENSES_*} (docs/company-rbac.md). El reparto vive aquí y no en el cliente.
 */
public enum PurchaseType {
    /** Productos del catálogo, con recepción de mercancía. */
    PURCHASE(PurchasingPermission.PURCHASES_READ, PurchasingPermission.PURCHASES_CREATE,
        PurchasingPermission.PURCHASES_UPDATE),
    /** Gasto operativo con un único importe. */
    EXPENSE(PurchasingPermission.EXPENSES_READ, PurchasingPermission.EXPENSES_CREATE,
        PurchasingPermission.EXPENSES_UPDATE),
    /** Activo fijo, con líneas descriptivas. */
    ASSET(PurchasingPermission.PURCHASES_READ, PurchasingPermission.PURCHASES_CREATE,
        PurchasingPermission.PURCHASES_UPDATE);

    private final PurchasingPermission read;
    private final PurchasingPermission create;
    private final PurchasingPermission update;

    PurchaseType(PurchasingPermission read, PurchasingPermission create, PurchasingPermission update) {
        this.read = read;
        this.create = create;
        this.update = update;
    }

    public PurchasingPermission readPermission() { return read; }
    public PurchasingPermission createPermission() { return create; }
    public PurchasingPermission updatePermission() { return update; }

    /** Compras y activos llevan líneas; los gastos, un importe. */
    public boolean hasLines() { return this != EXPENSE; }
}
