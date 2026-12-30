-- company_invitations: constraints Hibernate (ddl-auto) cannot express.
-- It runs on each startup AFTER Hibernate creates or updates the tables
-- (spring.jpa.defer-datasource-initialization). All the statements are idempotent.
-- Each CHECK is dropped and recreated in a single ALTER TABLE statement, which is atomic.
-- If an existing row violates a constraint, startup fails instead of going on without it.
-- Changing the definition of the partial index requires giving it a new name (IF NOT EXISTS does not
-- update it).

-- A single PENDING invitation per company and normalized email. The history does not count.
CREATE UNIQUE INDEX IF NOT EXISTS uk_company_invitations_pending_email
    ON company_invitations (company_id, email)
    WHERE status = 'PENDING';

ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_role_not_owner,
    ADD CONSTRAINT ck_company_invitations_role_not_owner
        CHECK (role <> 'OWNER');

ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_expiration,
    ADD CONSTRAINT ck_company_invitations_expiration
        CHECK (expires_at > created_at);

ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_token_hash_format,
    ADD CONSTRAINT ck_company_invitations_token_hash_format
        CHECK (token_hash ~ '^[0-9a-f]{64}$');

ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_accepted_fields,
    ADD CONSTRAINT ck_company_invitations_accepted_fields
        CHECK ((status = 'ACCEPTED' AND accepted_by IS NOT NULL AND accepted_at IS NOT NULL)
            OR (status <> 'ACCEPTED' AND accepted_by IS NULL AND accepted_at IS NULL));

ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_revoked_fields,
    ADD CONSTRAINT ck_company_invitations_revoked_fields
        CHECK ((status = 'REVOKED' AND revoked_by IS NOT NULL AND revoked_at IS NOT NULL)
            OR (status <> 'REVOKED' AND revoked_by IS NULL AND revoked_at IS NULL));

-- Declined by the recipient: who and when, only in DECLINED.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_declined_fields,
    ADD CONSTRAINT ck_company_invitations_declined_fields
        CHECK ((status = 'DECLINED' AND declined_by IS NOT NULL AND declined_at IS NOT NULL)
            OR (status <> 'DECLINED' AND declined_by IS NULL AND declined_at IS NULL));

-- Valid statuses. Hibernate generates company_invitations_status_check when CREATING the table, but ddl-auto=update
-- does not update it when the enum grows (DECLINED): in an existing database it would reject the new status. It is
-- replaced with a constraint of our own that this script maintains. Non-destructive migration: it only extends the
-- accepted values.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS company_invitations_status_check,
    DROP CONSTRAINT IF EXISTS ck_company_invitations_status,
    ADD CONSTRAINT ck_company_invitations_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REVOKED', 'DECLINED'));

-- Resends (token rotation): non-negative counter and last send within the invitation's life.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_resend,
    ADD CONSTRAINT ck_company_invitations_resend
        CHECK (resend_count >= 0 AND (last_sent_at IS NULL OR last_sent_at >= created_at));

-- Pending invitations of a recipient (GET /users/me/invitations inbox).
CREATE INDEX IF NOT EXISTS idx_company_invitations_email_pending
    ON company_invitations (email, expires_at)
    WHERE status = 'PENDING';

-- Valid roles: the same case as the status (company_invitations_role_check). See company-memberships.sql.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS company_invitations_role_check,
    DROP CONSTRAINT IF EXISTS ck_company_invitations_role,
    ADD CONSTRAINT ck_company_invitations_role
        CHECK (role IN ('OWNER', 'ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'));
