-- Cierres de invitaciones (company.invitation.closed v1): marca definitiva por invitacion. Un evento de entrega que
-- llegue despues del cierre (outbox concurrente, reintento, reproceso) nace CANCELLED en lugar de enviarse.
-- Solo identificadores: sin correo, token ni nombre de empresa. Idempotente: se ejecuta en cada arranque.
CREATE TABLE IF NOT EXISTS invitation_closures (
    invitation_id   uuid        PRIMARY KEY,
    company_id      bigint      NOT NULL,
    reason          varchar(20) NOT NULL,
    closed_at       timestamptz NOT NULL,
    source_event_id uuid        NOT NULL,
    recorded_at     timestamptz NOT NULL
);

ALTER TABLE invitation_closures
    DROP CONSTRAINT IF EXISTS ck_invitation_closures_reason,
    ADD CONSTRAINT ck_invitation_closures_reason CHECK (reason IN ('REVOKED', 'ACCEPTED', 'DECLINED'));

ALTER TABLE invitation_closures
    DROP CONSTRAINT IF EXISTS ck_invitation_closures_company_id,
    ADD CONSTRAINT ck_invitation_closures_company_id CHECK (company_id > 0);

-- Busqueda de las notificaciones de una invitacion (cierre y supersesion).
CREATE INDEX IF NOT EXISTS idx_notifications_reference
    ON notifications (reference_id, type)
    WHERE reference_id IS NOT NULL;
