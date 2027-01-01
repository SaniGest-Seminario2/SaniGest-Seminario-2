package com.sanigest.catalog.enums.permission;

/**
 * Company Service permissions ({@code CompanyPermission}) that this service uses. The names must match
 * exactly: Company Service answers INVALID_ARGUMENT to an unknown name. The role → permission matrix lives there
 * (docs/company-rbac.md), never here.
 */
public enum CatalogPermission {
    PRODUCTS_READ,
    /** Cost, profit, margin and stock value; without it, reads come without those amounts. */
    PRODUCTS_COST_READ,
    PRODUCTS_CREATE, PRODUCTS_UPDATE,
    /** Stock history. */
    INVENTORY_READ,
    /** Adjusting stock and recording physical counts. */
    INVENTORY_MANAGE,
    /** Exporting the Kardex, besides reading it. */
    REPORTS_EXPORT,
    /** Reserving stock: whoever can issue the invoice can set aside what they sell. */
    INVOICES_CREATE
}
