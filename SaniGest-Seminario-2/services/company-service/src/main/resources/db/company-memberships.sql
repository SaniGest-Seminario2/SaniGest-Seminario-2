-- company_memberships: invariants Hibernate (ddl-auto) cannot express. Idempotent; it runs on each startup
-- after Hibernate's DDL. If an existing row violates a rule, startup fails.

-- A single OWNER per company (single owner model). Together with the protection of the OWNER in the use cases
-- (they are not suspended or removed, they only change by transfer) it guarantees there is never an OWNER missing
-- or left over.
-- The transfer demotes the outgoing OWNER BEFORE promoting the new one (two UPDATEs in the same transaction).
CREATE UNIQUE INDEX IF NOT EXISTS uk_company_memberships_single_owner
    ON company_memberships (company_id)
    WHERE role = 'OWNER';

-- Member lists per company, status and seniority (pagination without N+1).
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

-- Valid roles. Hibernate generates company_memberships_role_check when CREATING the table, but ddl-auto=update does not
-- update it when the enum grows (SELLER): in an existing database it would reject the new role. This script replaces and
-- maintains it.
-- A new role in CompanyRole is also added here and in company-invitations.sql.
ALTER TABLE company_memberships
    DROP CONSTRAINT IF EXISTS company_memberships_role_check,
    DROP CONSTRAINT IF EXISTS ck_company_memberships_role,
    ADD CONSTRAINT ck_company_memberships_role
        CHECK (role IN ('OWNER', 'ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'));
