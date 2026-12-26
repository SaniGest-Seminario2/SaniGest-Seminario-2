package com.sanigest.company.enums;

/**
 * Catálogo de permisos que se evalúan dentro de una empresa concreta. Declarar permisos de módulos futuros
 * no implica que sus operaciones existan. Crear una empresa no es un permiso empresarial: es una operación
 * de plataforma que no requiere membresía previa.
 * <p>
 * Al agregar un permiso, asignarlo explícitamente en {@code CompanyRolePermissions}: ningún rol lo recibe
 * de forma implícita.
 */
public enum CompanyPermission {

    // Empresa
    COMPANY_READ,
    COMPANY_UPDATE,
    COMPANY_DELETE,
    /** Transferir la propiedad. Exclusivo del OWNER (no delegable). */
    COMPANY_OWNERSHIP_TRANSFER,
    /** Ver la configuración (preferencias, datos fiscales y saldos de apertura). */
    COMPANY_SETTINGS_READ,
    /** Cambiar la configuración. */
    COMPANY_SETTINGS_UPDATE,

    // Suscripción a SaniGest
    SUBSCRIPTION_READ,
    /** Pagar, cancelar o cambiar el plan. Exclusivo del OWNER. */
    SUBSCRIPTION_MANAGE,

    // Miembros
    MEMBERS_READ,
    MEMBERS_INVITE,
    MEMBERS_UPDATE_ROLE,
    /** Suspender y reactivar membresías. */
    MEMBERS_UPDATE_STATUS,
    /** Dar de baja (INACTIVE) una membresía. */
    MEMBERS_REMOVE,

    // Invitaciones
    INVITATIONS_READ,
    INVITATIONS_RESEND,
    INVITATIONS_REVOKE,

    // Clientes
    CUSTOMERS_READ,
    CUSTOMERS_CREATE,
    CUSTOMERS_UPDATE,
    CUSTOMERS_DELETE,

    // Productos
    PRODUCTS_READ,
    /** Ver costo, beneficio, margen y valor de las existencias. Sin él, la ficha llega sin esos importes. */
    PRODUCTS_COST_READ,
    PRODUCTS_CREATE,
    PRODUCTS_UPDATE,
    PRODUCTS_DELETE,

    // Proveedores
    SUPPLIERS_READ,
    SUPPLIERS_CREATE,
    SUPPLIERS_UPDATE,
    SUPPLIERS_DELETE,

    // Ventas
    SALES_READ,
    SALES_CREATE,
    SALES_UPDATE,
    SALES_CANCEL,

    // Facturación
    INVOICES_READ,
    INVOICES_CREATE,
    INVOICES_CANCEL,
    /** Reenviar a la DGII una factura electrónica rechazada. Aparte de INVOICES_CREATE: se conserva en solo lectura. */
    INVOICES_RESEND,

    // Pagos
    PAYMENTS_READ,
    PAYMENTS_CREATE,
    PAYMENTS_CANCEL,

    // Compras
    PURCHASES_READ,
    PURCHASES_CREATE,
    PURCHASES_UPDATE,
    PURCHASES_CANCEL,

    // Gastos
    EXPENSES_READ,
    EXPENSES_CREATE,
    EXPENSES_UPDATE,
    EXPENSES_CANCEL,

    // Inventario
    INVENTORY_READ,
    INVENTORY_MANAGE,

    // Finanzas
    FINANCE_READ,
    FINANCE_MANAGE,
    /** Cerrar un mes: nadie registra, edita ni anula nada con fecha en él (docs/month-close.md). */
    MONTHS_CLOSE,
    /** Reabrir un mes cerrado, con motivo. */
    MONTHS_REOPEN,

    // Cuentas por cobrar
    RECEIVABLES_READ,
    RECEIVABLES_MANAGE,

    // Cuentas por pagar
    PAYABLES_READ,
    PAYABLES_MANAGE,

    // Caja
    /** Ver los turnos de caja de todos los cajeros. Operar el turno propio exige PAYMENTS_CREATE. */
    CASH_SESSIONS_READ,

    // Reportes
    REPORTS_READ,
    /** Proyección de ventas y alertas. Además del rol, exige el plan Pro ({@code SubscriptionPlan.includes}). */
    INSIGHTS_READ,
    REPORTS_EXPORT
}
