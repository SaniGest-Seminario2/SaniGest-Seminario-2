package com.sanigest.purchasing.enums;

/**
 * Permisos de Company Service ({@code CompanyPermission}) que usa este servicio. Los nombres deben coincidir
 * exactamente: Company Service responde INVALID_ARGUMENT ante un nombre desconocido. La matriz rol → permiso vive allí
 * (docs/company-rbac.md), nunca aquí.
 */
public enum PurchasingPermission {
    SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE, SUPPLIERS_DELETE,
    PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE,
    EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE,
    PAYABLES_READ, PAYABLES_MANAGE,
    REPORTS_READ, REPORTS_EXPORT
}
