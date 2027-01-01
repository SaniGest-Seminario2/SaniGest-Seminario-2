package com.sanigest.purchasing.enums.type;

import com.sanigest.purchasing.enums.permission.PurchasingPermission;

/**
 * Operation type. It decides the fields that are accepted and the permissions it requires: purchases and assets
 * use {@code PURCHASES_*}; expenses, {@code EXPENSES_*} (docs/company-rbac.md). The split lives here and not in
 * the client.
 */
public enum PurchaseType {
    /** Catalog products, with receipt of goods. */
    PURCHASE(PurchasingPermission.PURCHASES_READ, PurchasingPermission.PURCHASES_CREATE,
        PurchasingPermission.PURCHASES_UPDATE),
    /** Operating expense with a single amount. */
    EXPENSE(PurchasingPermission.EXPENSES_READ, PurchasingPermission.EXPENSES_CREATE,
        PurchasingPermission.EXPENSES_UPDATE),
    /** Fixed asset, with descriptive lines. */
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

    /** Purchases and assets have lines; expenses, one amount. */
    public boolean hasLines() { return this != EXPENSE; }
}
