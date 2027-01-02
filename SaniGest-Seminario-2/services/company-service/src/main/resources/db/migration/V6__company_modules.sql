-- Modules that each company turned on or off. Without a row, the module has the default of CompanyModule.
CREATE TABLE company_modules (
    company_id BIGINT         NOT NULL,
    module     VARCHAR(30)    NOT NULL,
    enabled    BOOLEAN        NOT NULL,
    updated_by UUID           NOT NULL,
    updated_at TIMESTAMPTZ(6) NOT NULL,
    PRIMARY KEY (company_id, module),
    CONSTRAINT fk_company_modules_company FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE,
    -- A new value in CompanyModule is added here. The ones that are always on have no row.
    CONSTRAINT ck_company_modules_module CHECK (module IN (
        'POS', 'WAREHOUSES', 'ACCOUNTING', 'FIXED_ASSETS', 'BUDGETS', 'APPROVALS', 'PAYROLL', 'ASSISTANT'))
);

-- A new value in AuditAction is added here.
ALTER TABLE audit_events DROP CONSTRAINT ck_audit_events_action;
ALTER TABLE audit_events ADD CONSTRAINT ck_audit_events_action CHECK (action IN (
    'COMPANY_CREATED', 'INVITATION_CREATED', 'INVITATION_RESENT', 'INVITATION_REVOKED', 'INVITATION_ACCEPTED',
    'INVITATION_DECLINED', 'MEMBER_ROLE_CHANGED', 'MEMBER_SUSPENDED', 'MEMBER_REACTIVATED', 'MEMBER_REMOVED',
    'MEMBER_REJOINED', 'OWNERSHIP_TRANSFERRED', 'COMPANY_SETTINGS_UPDATED', 'MONTH_CLOSED', 'MONTH_REOPENED',
    'TAX_FILED', 'TAX_FILING_UNDONE', 'SUBSCRIPTION_ACTIVATED', 'SUBSCRIPTION_RENEWAL_CHANGED', 'COMPANY_MODULE_CHANGED'));
