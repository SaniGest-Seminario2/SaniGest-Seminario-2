-- Cuentas por cobrar y cobros: restricciones que Hibernate no expresa. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate y de db/invoices.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.

-- Correlativo de recibos por empresa (PaymentNumberSequence).
CREATE TABLE IF NOT EXISTS payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- El numero de recibo es unico dentro de cada empresa: garantia final del correlativo.
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoice_payments_company_number ON invoice_payments (company_id, number);

-- Cobro idempotente: la misma clave en la empresa es el mismo cobro (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoice_payments_company_idempotency_key
    ON invoice_payments (company_id, idempotency_key);

-- Historial de una factura y "Cobrado en el periodo".
CREATE INDEX IF NOT EXISTS ix_invoice_payments_invoice ON invoice_payments (company_id, invoice_id, payment_date);
CREATE INDEX IF NOT EXISTS ix_invoice_payments_date ON invoice_payments (company_id, payment_date);

-- Listado de cuentas por cobrar: emitidas a credito y saldos iniciales, por vencimiento.
DROP INDEX IF EXISTS ix_invoices_company_receivables;
CREATE INDEX IF NOT EXISTS ix_invoices_company_open_accounts
    ON invoices (company_id, due_date, number)
    WHERE status IN ('ISSUED', 'OPENING_BALANCE') AND payment_condition = 'CREDIT';

ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS fk_invoice_payments_invoice;
ALTER TABLE invoice_payments ADD CONSTRAINT fk_invoice_payments_invoice
    FOREIGN KEY (invoice_id) REFERENCES invoices (id);

ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS ck_invoice_payments_values;
ALTER TABLE invoice_payments ADD CONSTRAINT ck_invoice_payments_values
    CHECK (company_id > 0 AND amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
        AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));

-- Lo que retuvo el cliente va dentro del importe. Si lo es todo no entro dinero: ni medio ni cuenta.
ALTER TABLE invoice_payments ALTER COLUMN method DROP NOT NULL;
ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS ck_invoice_payments_withheld;
ALTER TABLE invoice_payments ADD CONSTRAINT ck_invoice_payments_withheld
    CHECK (COALESCE(isr_withheld, 0) >= 0 AND COALESCE(itbis_withheld, 0) >= 0
        AND COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) <= amount
        AND (COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) = amount) = (method IS NULL)
        AND (method IS NOT NULL OR account_id IS NULL));

-- Estado de pago coherente con el saldo en las emitidas.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_payment_status_balance;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_payment_status_balance
    CHECK (payment_status IS NULL
        OR (payment_status = 'PAID' AND balance = 0)
        OR (payment_status = 'PENDING' AND balance = total - COALESCE(credited, 0))
        OR (payment_status = 'PARTIAL' AND balance > 0 AND balance < total - COALESCE(credited, 0)));

-- Los automaticos no tienen usuario.
ALTER TABLE collection_reminders ALTER COLUMN sent_by DROP NOT NULL;

-- Un recordatorio de cobro por cuenta y dia. Se borran con un saldo inicial importado por error.
CREATE UNIQUE INDEX IF NOT EXISTS uk_collection_reminders_invoice_day
    ON collection_reminders (company_id, invoice_id, sent_on);

ALTER TABLE collection_reminders DROP CONSTRAINT IF EXISTS fk_collection_reminders_invoice;
ALTER TABLE collection_reminders ADD CONSTRAINT fk_collection_reminders_invoice
    FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE CASCADE;
