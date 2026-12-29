package com.sanigest.company.policy;

import static com.sanigest.company.enums.CompanyPermission.*;

import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Política estática e inmutable de permisos por rol empresarial (RBAC). Sin dependencias de infraestructura.
 * <p>
 * Cada permiso se asigna de forma explícita: no se usa {@code EnumSet.allOf} ni el orden del enum, de modo que
 * un permiso nuevo no se concede a ningún rol hasta revisarlo. Todo lo no asignado se deniega.
 * <p>
 * La matriz solo responde "¿este rol puede ejecutar esta acción?". Las invariantes sobre el rol objetivo
 * (por ejemplo, que ADMIN no pueda asignar OWNER) pertenecen a cada caso de uso; ver docs/company-rbac.md.
 */
public final class CompanyRolePermissions {

    private static final Set<CompanyPermission> READ_ONLY = EnumSet.of(
        COMPANY_READ, CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ, SALES_READ, INVOICES_READ,
        PAYMENTS_READ, PURCHASES_READ, EXPENSES_READ, INVENTORY_READ, FINANCE_READ, RECEIVABLES_READ, PAYABLES_READ, REPORTS_READ,
        INSIGHTS_READ);

    private static final Set<CompanyPermission> ADMIN_PERMISSIONS = EnumSet.of(
        COMPANY_READ, COMPANY_UPDATE, COMPANY_SETTINGS_READ, COMPANY_SETTINGS_UPDATE, SUBSCRIPTION_READ,
        MEMBERS_READ, MEMBERS_INVITE, MEMBERS_UPDATE_ROLE, MEMBERS_UPDATE_STATUS, MEMBERS_REMOVE,
        INVITATIONS_READ, INVITATIONS_RESEND, INVITATIONS_REVOKE,
        CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE, CUSTOMERS_DELETE,
        PRODUCTS_READ, PRODUCTS_COST_READ, PRODUCTS_CREATE, PRODUCTS_UPDATE, PRODUCTS_DELETE,
        SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE, SUPPLIERS_DELETE,
        SALES_READ, SALES_CREATE, SALES_UPDATE, SALES_CANCEL,
        INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL, INVOICES_RESEND,
        PAYMENTS_READ, PAYMENTS_CREATE, PAYMENTS_CANCEL,
        PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE, PURCHASES_CANCEL,
        EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE, EXPENSES_CANCEL,
        INVENTORY_READ, INVENTORY_MANAGE,
        FINANCE_READ, FINANCE_MANAGE, MONTHS_CLOSE, MONTHS_REOPEN,
        RECEIVABLES_READ, RECEIVABLES_MANAGE,
        PAYABLES_READ, PAYABLES_MANAGE,
        CASH_SESSIONS_READ,
        REPORTS_READ, INSIGHTS_READ, REPORTS_EXPORT);

    /**
     * Lo único permitido con la suscripción vencida: consultar, exportar, pagar y dejar válida una factura ya emitida que
     * la DGII rechazó (corregir el cliente y reenviarla). Explícito, como el resto de la política: un permiso nuevo queda
     * bloqueado hasta revisarlo.
     */
    private static final Set<CompanyPermission> ALLOWED_WHEN_READ_ONLY = Set.copyOf(EnumSet.of(
        COMPANY_READ, COMPANY_SETTINGS_READ, SUBSCRIPTION_READ, SUBSCRIPTION_MANAGE, MEMBERS_READ, INVITATIONS_READ,
        CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ, SALES_READ, INVOICES_READ, PAYMENTS_READ,
        PURCHASES_READ, EXPENSES_READ, INVENTORY_READ, FINANCE_READ, RECEIVABLES_READ, PAYABLES_READ,
        CASH_SESSIONS_READ, REPORTS_READ, REPORTS_EXPORT,
        CUSTOMERS_UPDATE, INVOICES_RESEND));

    private static final Map<CompanyRole, Set<CompanyPermission>> POLICY = build();

    private CompanyRolePermissions() {}

    private static Map<CompanyRole, Set<CompanyPermission>> build() {
        var policy = new EnumMap<CompanyRole, Set<CompanyPermission>>(CompanyRole.class);

        // OWNER: todo lo de ADMIN más COMPANY_DELETE, COMPANY_OWNERSHIP_TRANSFER y SUBSCRIPTION_MANAGE, exclusivos.
        var owner = EnumSet.copyOf(ADMIN_PERMISSIONS);
        owner.add(COMPANY_DELETE);
        owner.add(COMPANY_OWNERSHIP_TRANSFER);
        owner.add(SUBSCRIPTION_MANAGE);
        policy.put(CompanyRole.OWNER, owner);

        policy.put(CompanyRole.ADMIN, ADMIN_PERMISSIONS);

        policy.put(CompanyRole.BILLER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE,
            PRODUCTS_READ, INVENTORY_READ,
            SALES_READ, SALES_CREATE, SALES_UPDATE,
            INVOICES_READ, INVOICES_CREATE, INVOICES_RESEND,
            PAYMENTS_READ, RECEIVABLES_READ));

        // El cajero cobra: busca la factura y registra el pago. No factura (lo hace BILLER) ni ve cuánto vende la empresa.
        policy.put(CompanyRole.CASHIER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, PRODUCTS_READ, INVENTORY_READ,
            INVOICES_READ,
            PAYMENTS_READ, PAYMENTS_CREATE,
            RECEIVABLES_READ));

        // El vendedor de mostrador vende, fía y cobra en su propio turno: lo de CASHIER más facturar. No ve cuánto vende la
        // empresa. CUSTOMERS_CREATE: registra a quien le fía, y la primera venta crea la ficha "Consumidor final".
        policy.put(CompanyRole.SELLER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, CUSTOMERS_CREATE,
            PRODUCTS_READ, INVENTORY_READ,
            INVOICES_READ, INVOICES_CREATE,
            PAYMENTS_READ, PAYMENTS_CREATE,
            RECEIVABLES_READ));

        policy.put(CompanyRole.PURCHASING_MANAGER, EnumSet.of(
            COMPANY_READ,
            PRODUCTS_READ, PRODUCTS_COST_READ, PRODUCTS_CREATE, PRODUCTS_UPDATE,
            SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE,
            PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE, PURCHASES_CANCEL,
            INVENTORY_READ, INVENTORY_MANAGE,
            PAYABLES_READ));

        // El contador consulta la configuración (saldos de apertura, ITBIS), pero no la cambia. Cierra meses y no los
        // reabre: cambiar lo ya declarado lo decide quien administra la empresa.
        policy.put(CompanyRole.ACCOUNTANT, EnumSet.of(
            COMPANY_READ, COMPANY_SETTINGS_READ,
            CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ,
            SALES_READ, INVOICES_READ, PAYMENTS_READ, PURCHASES_READ,
            EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE,
            INVENTORY_READ,
            FINANCE_READ, FINANCE_MANAGE, MONTHS_CLOSE,
            RECEIVABLES_READ, RECEIVABLES_MANAGE,
            PAYABLES_READ, PAYABLES_MANAGE,
            CASH_SESSIONS_READ,
            REPORTS_READ, INSIGHTS_READ, REPORTS_EXPORT));

        policy.put(CompanyRole.VIEWER, READ_ONLY);

        // Copias inmutables: ni el mapa ni los conjuntos pueden modificarse desde fuera.
        var immutable = new EnumMap<CompanyRole, Set<CompanyPermission>>(CompanyRole.class);
        policy.forEach((role, permissions) -> immutable.put(role, Set.copyOf(permissions)));
        return Map.copyOf(immutable);
    }

    /** Permisos del rol; conjunto vacío e inmutable si el rol es nulo o no tiene política. */
    public static Set<CompanyPermission> getPermissions(CompanyRole role) {
        if (role == null) return Set.of();
        return POLICY.getOrDefault(role, Set.of());
    }

    /** {@code true} si el permiso sigue disponible con la empresa en solo lectura. */
    public static boolean allowedWhenReadOnly(CompanyPermission permission) {
        return ALLOWED_WHEN_READ_ONLY.contains(permission);
    }

    /** {@code true} solo si el permiso está asignado explícitamente al rol. */
    public static boolean hasPermission(CompanyRole role, CompanyPermission permission) {
        return permission != null && getPermissions(role).contains(permission);
    }
}
