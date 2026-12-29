-- company_invitations: restricciones que Hibernate (ddl-auto) no puede expresar.
-- Se ejecuta en cada arranque DESPUES de que Hibernate cree o actualice las tablas
-- (spring.jpa.defer-datasource-initialization). Todas las sentencias son idempotentes.
-- Cada CHECK se elimina y se recrea en una unica sentencia ALTER TABLE, que es atomica.
-- Si una fila existente viola una restriccion, el arranque falla en lugar de continuar sin ella.
-- Cambiar la definicion del indice parcial exige darle un nombre nuevo (IF NOT EXISTS no lo actualiza).

-- Una sola invitacion PENDING por empresa y correo normalizado. El historial no cuenta.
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

-- Rechazo por el destinatario: quien y cuando, solo en DECLINED.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_declined_fields,
    ADD CONSTRAINT ck_company_invitations_declined_fields
        CHECK ((status = 'DECLINED' AND declined_by IS NOT NULL AND declined_at IS NOT NULL)
            OR (status <> 'DECLINED' AND declined_by IS NULL AND declined_at IS NULL));

-- Estados validos. Hibernate genera company_invitations_status_check al CREAR la tabla, pero ddl-auto=update no lo
-- actualiza cuando el enum crece (DECLINED): en una base existente rechazaria el estado nuevo. Se reemplaza por una
-- restriccion propia que este script mantiene. Migracion no destructiva: solo amplia los valores admitidos.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS company_invitations_status_check,
    DROP CONSTRAINT IF EXISTS ck_company_invitations_status,
    ADD CONSTRAINT ck_company_invitations_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REVOKED', 'DECLINED'));

-- Reenvios (rotacion del token): contador no negativo y ultimo envio dentro de la vida de la invitacion.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS ck_company_invitations_resend,
    ADD CONSTRAINT ck_company_invitations_resend
        CHECK (resend_count >= 0 AND (last_sent_at IS NULL OR last_sent_at >= created_at));

-- Invitaciones pendientes de un destinatario (bandeja GET /users/me/invitations).
CREATE INDEX IF NOT EXISTS idx_company_invitations_email_pending
    ON company_invitations (email, expires_at)
    WHERE status = 'PENDING';

-- Roles validos: el mismo caso que el estado (company_invitations_role_check). Ver company-memberships.sql.
ALTER TABLE company_invitations
    DROP CONSTRAINT IF EXISTS company_invitations_role_check,
    DROP CONSTRAINT IF EXISTS ck_company_invitations_role,
    ADD CONSTRAINT ck_company_invitations_role
        CHECK (role IN ('OWNER', 'ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'));
