package com.sanigest.billing.enums;

/**
 * Permisos de Company Service ({@code CompanyPermission}) que usa este servicio. Los nombres deben coincidir
 * exactamente: Company Service responde INVALID_ARGUMENT ante un nombre desconocido. La matriz rol → permiso vive allí
 * (docs/company-rbac.md), nunca aquí.
 * <p>
 * No existe {@code INVOICES_UPDATE}: editar un borrador exige {@code INVOICES_CREATE} (quien puede crearlo puede
 * corregirlo antes de emitir). {@code INVOICES_CANCEL} permite emitir notas de crédito: anular una
 * factura es acreditarla entera. Las cotizaciones usan los dos primeros: quien factura es quien cotiza.
 * <p>
 * Cuentas por cobrar: {@code RECEIVABLES_READ} (listado y ficha), {@code PAYMENTS_READ} (historial de cobros) y
 * {@code PAYMENTS_CREATE} (registrar un cobro). {@code RECEIVABLES_MANAGE}: importar y eliminar saldos iniciales.
 * {@code PAYMENTS_CANCEL} aún no tiene operaciones.
 * <p>
 * Ventas: {@code SALES_READ} (consulta de las facturas emitidas; docs/sale-api.md).
 * <p>
 * Caja: operar el turno propio (abrir, cerrar y cobrar) exige {@code PAYMENTS_CREATE}; {@code CASH_SESSIONS_READ} permite
 * ver los turnos de todos los cajeros (sin él, solo los propios).
 * <p>
 * Ingresos y egresos: {@code FINANCE_READ} (listado y detalle) y {@code FINANCE_MANAGE} (registrar, anular y
 * adjuntar el soporte de un movimiento manual). {@code REPORTS_EXPORT}, además del primero, para exportarlos.
 * {@code PURCHASES_CREATE}, {@code EXPENSES_CREATE} y {@code PAYABLES_MANAGE} son de Purchasing Service: aquí solo permiten
 * consultar las cuentas de dinero.
 * <p>
 * Formatos 607 y 608: {@code REPORTS_READ}, {@code INVOICES_READ} y {@code PAYMENTS_READ}; los archivos, además,
 * {@code REPORTS_EXPORT}.
 * <p>
 * Rangos de comprobantes: {@code COMPANY_SETTINGS_READ} y {@code COMPANY_SETTINGS_UPDATE}, como el resto de la configuración fiscal.
 */
public enum BillingPermission {
    INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL, INVOICES_RESEND, SALES_READ, RECEIVABLES_READ, RECEIVABLES_MANAGE, PAYMENTS_READ, PAYMENTS_CREATE,
    CASH_SESSIONS_READ,
    FINANCE_READ, FINANCE_MANAGE, PURCHASES_CREATE, EXPENSES_CREATE, PAYABLES_MANAGE, REPORTS_READ, REPORTS_EXPORT, COMPANY_SETTINGS_READ, COMPANY_SETTINGS_UPDATE
}
