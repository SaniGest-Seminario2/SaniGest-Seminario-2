package com.sanigest.billing.enums;

/**
 * Permisos de Company Service ({@code CompanyPermission}) que usa este servicio. Los nombres deben coincidir
 * exactamente: Company Service responde INVALID_ARGUMENT ante un nombre desconocido. La matriz rol → permiso vive allí
 * (docs/company-rbac.md), nunca aquí.
 * <p>
 * No existe {@code INVOICES_UPDATE}: editar un borrador exige {@code INVOICES_CREATE} (quien puede crearlo puede
 * corregirlo antes de emitir). {@code INVOICES_CANCEL} queda para la anulación (fuera de alcance).
 */
public enum BillingPermission {
    INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL
}
