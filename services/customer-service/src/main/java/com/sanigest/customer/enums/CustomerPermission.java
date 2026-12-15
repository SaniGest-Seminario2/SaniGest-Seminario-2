package com.sanigest.customer.enums;

/**
 * Permisos de Company Service ({@code CompanyPermission}) que usa este servicio. Los nombres deben coincidir
 * exactamente: Company Service responde INVALID_ARGUMENT ante un nombre desconocido. La matriz rol → permiso vive allí
 * (docs/company-rbac.md), nunca aquí.
 */
public enum CustomerPermission {
    CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE, CUSTOMERS_DELETE
}
