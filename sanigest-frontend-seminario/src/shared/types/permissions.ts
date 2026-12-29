/**
 * Permisos que usa el frontend (los nombres coinciden con `CompanyPermission` de Company Service). Tiparlos evita que
 * un error de escritura oculte una pantalla para siempre sin que nadie lo note: `usePermission('MEMBER_READ')` no
 * compila. Agregar aquí solo los que alguna pantalla consulte.
 */
export const PERMISSIONS = [
  'COMPANY_READ',
  'COMPANY_OWNERSHIP_TRANSFER',
  'COMPANY_SETTINGS_READ',
  'COMPANY_SETTINGS_UPDATE',
  // Suscripción a SaniGest: pagar y cambiar el plan es solo del propietario.
  'SUBSCRIPTION_READ',
  'SUBSCRIPTION_MANAGE',
  'MEMBERS_READ',
  'MEMBERS_UPDATE_ROLE',
  'MEMBERS_UPDATE_STATUS',
  'MEMBERS_REMOVE',
  'MEMBERS_INVITE',
  'INVITATIONS_READ',
  'INVITATIONS_REVOKE',
  'INVITATIONS_RESEND',
  'CUSTOMERS_READ',
  'CUSTOMERS_CREATE',
  'CUSTOMERS_UPDATE',
  'SUPPLIERS_READ',
  'SUPPLIERS_CREATE',
  'SUPPLIERS_UPDATE',
  'PRODUCTS_READ',
  // Costo, beneficio, margen y valor de existencias: BILLER, CASHIER y SELLER no lo tienen (el servidor los omite).
  'PRODUCTS_COST_READ',
  'PRODUCTS_CREATE',
  'PRODUCTS_UPDATE',
  // Historial de existencias de un producto: lo tienen todos los roles.
  'INVENTORY_READ',
  // Ajustes y conteo físico: OWNER, ADMIN y PURCHASING_MANAGER.
  'INVENTORY_MANAGE',
  // Compras y activos (PURCHASES_*) y gastos (EXPENSES_*): ver src/features/purchases/api/contract.md.
  'PURCHASES_READ',
  'PURCHASES_CREATE',
  'PURCHASES_UPDATE',
  'EXPENSES_READ',
  'EXPENSES_CREATE',
  'EXPENSES_UPDATE',
  // Ventas (src/features/sales/api/contract.md): consulta de facturas emitidas.
  'SALES_READ',
  // Dashboard (docs/analytics-api.md del backend): lo tienen OWNER, ADMIN, ACCOUNTANT y VIEWER.
  'REPORTS_READ',
  // Proyección y alertas: los mismos roles que REPORTS_READ, pero solo si el plan de la empresa es Pro.
  'INSIGHTS_READ',
  // Descargar datos (CSV de ventas): OWNER, ADMIN y ACCOUNTANT.
  'REPORTS_EXPORT',
  // Facturación: Company Service no define INVOICES_UPDATE; editar un borrador exige INVOICES_CREATE
  // (src/features/invoices/api/contract.md).
  'INVOICES_READ',
  'INVOICES_CREATE',
  // Reenviar a la DGII una factura rechazada; se conserva con la suscripción vencida.
  'INVOICES_RESEND',
  // Emitir notas de crédito (así se anula una factura emitida): OWNER y ADMIN.
  'INVOICES_CANCEL',
  // Cuentas por cobrar y cobros (src/features/receivables/api/contract.md). RECEIVABLES_MANAGE: saldos
  // iniciales; PAYMENTS_CANCEL (anular cobros) queda fuera de alcance.
  'RECEIVABLES_READ',
  'RECEIVABLES_MANAGE',
  'PAYMENTS_READ',
  'PAYMENTS_CREATE',
  // Cuentas por pagar y pagos a proveedores (src/features/payables/api/contract.md). PAYABLES_MANAGE registra pagos
  // (propuesta: no hay un PAYMENTS_* del lado de proveedores).
  'PAYABLES_READ',
  'PAYABLES_MANAGE',
  // Caja (src/features/cash/api/contract.md): historial de turnos de todos los cajeros.
  'CASH_SESSIONS_READ',
  // Ingresos y egresos (src/features/movements/api/contract.md): FINANCE_MANAGE registra movimientos manuales.
  'FINANCE_READ',
  'FINANCE_MANAGE',
  // Cierre de mes (docs/month-close.md del backend): cerrar, OWNER, ADMIN y ACCOUNTANT; reabrir, OWNER y ADMIN.
  'MONTHS_CLOSE',
  'MONTHS_REOPEN',
] as const

export type Permission = (typeof PERMISSIONS)[number]
