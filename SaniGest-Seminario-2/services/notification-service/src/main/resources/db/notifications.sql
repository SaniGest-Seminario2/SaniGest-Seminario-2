-- notifications: restricciones e indices que Hibernate (ddl-auto: update) no puede expresar.
-- Mismo mecanismo que Company Service: spring.sql.init lo ejecuta tras la DDL de Hibernate en cada arranque.
-- Es idempotente (IF NOT EXISTS / DROP IF EXISTS + ADD). Ninguna condicion de indice parcial usa la hora actual.
-- No hay claves foraneas: company_id y reference_id son referencias logicas a otros servicios.

-- Identidad de la entrega: un mismo evento no puede generar dos entregas equivalentes (mismo tipo, canal y
-- destinatario normalizado). Su columna inicial tambien sirve a las busquedas por source_event_id.
CREATE UNIQUE INDEX IF NOT EXISTS uk_notifications_source_delivery
    ON notifications (source_event_id, type, channel, recipient);

-- Delivery Worker: notificaciones PENDING elegibles, en el orden de reclamacion (next_attempt_at, created_at, id).
CREATE INDEX IF NOT EXISTS idx_notifications_pending
    ON notifications (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

-- Delivery Worker: recuperacion de leases vencidos.
CREATE INDEX IF NOT EXISTS idx_notifications_processing_lease
    ON notifications (locked_until)
    WHERE status = 'PROCESSING';

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_attempts,
    ADD CONSTRAINT ck_notifications_attempts CHECK (attempts >= 0);

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_template_version,
    ADD CONSTRAINT ck_notifications_template_version CHECK (template_version > 0);

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_text_fields,
    ADD CONSTRAINT ck_notifications_text_fields
        CHECK (btrim(source_service) <> '' AND btrim(recipient) <> '' AND btrim(template_key) <> ''
            AND (reference_id IS NULL OR btrim(reference_id) <> '')
            AND (correlation_id IS NULL OR btrim(correlation_id) <> ''));

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_company_id,
    ADD CONSTRAINT ck_notifications_company_id CHECK (company_id IS NULL OR company_id > 0);

-- expires_at > created_at salvo en una notificacion registrada ya vencida (Inbox: el evento llego despues de
-- expirar), que nace EXPIRED y nunca queda disponible para envio. Relaja la version anterior de esta regla,
-- asi que el DROP + ADD de cada arranque es compatible con las filas existentes.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_dates,
    ADD CONSTRAINT ck_notifications_dates
        CHECK (updated_at >= created_at
            AND (expires_at IS NULL OR expires_at > created_at OR status = 'EXPIRED')
            AND (sent_at IS NULL OR sent_at >= created_at));

-- SENT <=> sent_at informado.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_sent,
    ADD CONSTRAINT ck_notifications_sent
        CHECK ((status = 'SENT') = (sent_at IS NOT NULL));

-- PROCESSING <=> lease completo (locked_by, locked_until y claim_id); fuera de PROCESSING no hay lease.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_claim,
    ADD CONSTRAINT ck_notifications_claim
        CHECK ((status = 'PROCESSING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL AND claim_id IS NOT NULL)
            OR (status <> 'PROCESSING' AND locked_by IS NULL AND locked_until IS NULL AND claim_id IS NULL));

-- Una notificacion reclamada, enviada o con entrega desconocida ha consumido al menos un intento.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_claimed_attempts,
    ADD CONSTRAINT ck_notifications_claimed_attempts
        CHECK (status NOT IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN') OR attempts > 0);

-- ===== Delivery Worker =====
-- Valores del enum NotificationStatus. Hibernate (ddl-auto: update) crea notifications_status_check al crear la tabla,
-- pero no la amplia al anadir valores: se recrea aqui con DELIVERY_UNKNOWN. Compatible con las filas existentes.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_status_check,
    ADD CONSTRAINT notifications_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'CANCELLED', 'EXPIRED', 'DELIVERY_UNKNOWN'));

-- delivery_started_at: inicio confirmado de la operacion SMTP. Solo puede quedar informado mientras se procesa o
-- cuando el resultado lo necesita para trazabilidad (SENT, DELIVERY_UNKNOWN, FAILED tras un rechazo SMTP). PENDING
-- (reintento por no aceptacion cierta), EXPIRED y CANCELLED nunca lo conservan. DELIVERY_UNKNOWN siempre lo tiene:
-- solo hay ambiguedad si el envio pudo empezar.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_delivery_started,
    ADD CONSTRAINT ck_notifications_delivery_started
        CHECK ((delivery_started_at IS NULL OR status IN ('PROCESSING', 'SENT', 'DELIVERY_UNKNOWN', 'FAILED'))
            AND (status <> 'DELIVERY_UNKNOWN' OR delivery_started_at IS NOT NULL)
            AND (delivery_started_at IS NULL OR delivery_started_at >= created_at));

-- smtp_message_id solo tras una aceptacion SMTP (SENT) o como evidencia tardia de una entrega desconocida.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS ck_notifications_smtp_message_id,
    ADD CONSTRAINT ck_notifications_smtp_message_id
        CHECK (smtp_message_id IS NULL OR (status IN ('SENT', 'DELIVERY_UNKNOWN') AND btrim(smtp_message_id) <> ''));

-- Tipos de notificacion. Hibernate genera notifications_type_check al crear la tabla con los valores del enum de ese
-- momento y ddl-auto: update nunca lo actualiza: una base creada antes de INVOICE_ISSUED rechazaria esas filas.
-- Al anadir un valor a NotificationType, anadirlo tambien aqui.
ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_type_check,
    ADD CONSTRAINT notifications_type_check CHECK (type IN ('COMPANY_INVITATION', 'INVOICE_ISSUED', 'SUBSCRIPTION_NOTICE',
        'COLLECTION_REMINDER'));
