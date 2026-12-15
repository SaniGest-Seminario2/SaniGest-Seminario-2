-- outbox_events: restricciones del publicador (reclamaciones con claim_id). Se ejecuta despues de
-- outbox-events.sql, que no se modifica. Idempotente: no borra filas ni columnas.

-- Compatibilidad: una fila PROCESSING sin claim_id solo puede venir de una version anterior al publicador.
-- Se devuelve a PENDING (sin consumir intentos) para que la nueva politica la reclame; asi nunca queda
-- bloqueada. Las reclamaciones validas siempre tienen claim_id, de modo que en ejecuciones posteriores no
-- afecta a ninguna fila.
UPDATE outbox_events
SET status = 'PENDING', locked_by = NULL, locked_until = NULL, updated_at = now(), version = version + 1
WHERE status = 'PROCESSING' AND claim_id IS NULL;

-- claim_id existe exactamente mientras el evento esta reclamado (PROCESSING).
ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_claim,
    ADD CONSTRAINT ck_outbox_events_claim
        CHECK ((status = 'PROCESSING') = (claim_id IS NOT NULL));

-- Un evento reclamado o publicado ha contado al menos un intento.
ALTER TABLE outbox_events
    DROP CONSTRAINT IF EXISTS ck_outbox_events_claimed_attempts,
    ADD CONSTRAINT ck_outbox_events_claimed_attempts
        CHECK (status NOT IN ('PROCESSING', 'PUBLISHED') OR attempts > 0);
