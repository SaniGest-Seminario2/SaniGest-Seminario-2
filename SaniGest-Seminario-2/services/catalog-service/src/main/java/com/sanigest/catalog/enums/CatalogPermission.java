package com.sanigest.catalog.enums;

/**
 * Permisos de Company Service ({@code CompanyPermission}) que usa este servicio. Los nombres deben coincidir
 * exactamente: Company Service responde INVALID_ARGUMENT ante un nombre desconocido. La matriz rol → permiso vive allí
 * (docs/company-rbac.md), nunca aquí.
 */
public enum CatalogPermission {
    PRODUCTS_READ,
    /** Costo, beneficio, margen y valor de las existencias; sin él, las lecturas llegan sin esos importes. */
    PRODUCTS_COST_READ,
    PRODUCTS_CREATE, PRODUCTS_UPDATE,
    /** Historial de existencias. */
    INVENTORY_READ,
    /** Ajustar existencias y registrar conteos físicos. */
    INVENTORY_MANAGE,
    /** Reservar existencias: quien puede emitir la factura puede apartar lo que vende. */
    INVOICES_CREATE
}
