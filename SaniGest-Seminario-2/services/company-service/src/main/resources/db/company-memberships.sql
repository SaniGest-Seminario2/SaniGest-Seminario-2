-- company_memberships: invariantes que Hibernate (ddl-auto) no puede expresar. Idempotente; se ejecuta en cada
-- arranque despues de la DDL de Hibernate. Si una fila existente viola una regla, el arranque falla.

-- Un unico OWNER por empresa (modelo de propietario unico). Junto con la proteccion del OWNER en los casos de uso
-- (no se suspende, no se da de baja, solo cambia por transferencia) garantiza que nunca falte ni sobre un OWNER.
-- La transferencia degrada al OWNER saliente ANTES de promover al nuevo (dos UPDATE en la misma transaccion).
CREATE UNIQUE INDEX IF NOT EXISTS uk_company_memberships_single_owner
    ON company_memberships (company_id)
    WHERE role = 'OWNER';

-- Listados de miembros por empresa, estado y antiguedad (paginacion sin N+1).
CREATE INDEX IF NOT EXISTS idx_company_memberships_company_status_created
    ON company_memberships (company_id, status, created_at);

ALTER TABLE company_memberships
    DROP CONSTRAINT IF EXISTS ck_company_memberships_owner_active,
    ADD CONSTRAINT ck_company_memberships_owner_active
        CHECK (role <> 'OWNER' OR status = 'ACTIVE');

ALTER TABLE company_memberships
    DROP CONSTRAINT IF EXISTS ck_company_memberships_dates,
    ADD CONSTRAINT ck_company_memberships_dates
        CHECK (updated_at >= created_at);

-- Roles validos. Hibernate genera company_memberships_role_check al CREAR la tabla, pero ddl-auto=update no lo actualiza
-- cuando el enum crece (SELLER): en una base existente rechazaria el rol nuevo. Este script lo sustituye y lo mantiene.
-- Un rol nuevo en CompanyRole se agrega tambien aqui y en company-invitations.sql.
ALTER TABLE company_memberships
    DROP CONSTRAINT IF EXISTS company_memberships_role_check,
    DROP CONSTRAINT IF EXISTS ck_company_memberships_role,
    ADD CONSTRAINT ck_company_memberships_role
        CHECK (role IN ('OWNER', 'ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'));
