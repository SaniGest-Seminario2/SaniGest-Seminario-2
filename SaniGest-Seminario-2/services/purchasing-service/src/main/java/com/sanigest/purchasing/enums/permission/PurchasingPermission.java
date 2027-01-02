package com.sanigest.purchasing.enums.permission;

/**
 * Company Service permissions ({@code CompanyPermission}) that this service uses. The names must match
 * exactly: Company Service answers INVALID_ARGUMENT to an unknown name. The role → permission matrix lives there,
 * never here.
 */
public enum PurchasingPermission {
    SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE,
    PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE,
    EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE,
    PAYABLES_READ, PAYABLES_MANAGE,
    REPORTS_READ, REPORTS_EXPORT,
    /** Catalog Service's: here it only allows asking whether a purchase mentions an item. */
    PRODUCTS_UPDATE,
    /** Besides the others, in the 606, the IT-1 and the electronic invoices received. Only Dominican companies have it. */
    DGII_MODULES
}
