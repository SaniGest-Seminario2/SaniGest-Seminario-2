-- Facturas recurrentes (docs/recurring-invoice-api.md): restricciones que Hibernate no expresa. Idempotente, como invoices.sql.

CREATE UNIQUE INDEX IF NOT EXISTS uk_recurring_invoices_idempotency_key ON recurring_invoices (company_id, idempotency_key);
CREATE INDEX IF NOT EXISTS ix_recurring_invoices_company_created_at ON recurring_invoices (company_id, created_at DESC);
-- La tarea que crea los borradores.
CREATE INDEX IF NOT EXISTS ix_recurring_invoices_due ON recurring_invoices (next_date) WHERE status = 'ACTIVE';

ALTER TABLE recurring_invoices DROP CONSTRAINT IF EXISTS fk_recurring_invoices_last_invoice;
ALTER TABLE recurring_invoices ADD CONSTRAINT fk_recurring_invoices_last_invoice
    FOREIGN KEY (last_invoice_id) REFERENCES invoices (id);
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS fk_invoices_recurring_invoice;
ALTER TABLE invoices ADD CONSTRAINT fk_invoices_recurring_invoice
    FOREIGN KEY (recurring_invoice_id) REFERENCES recurring_invoices (id);

ALTER TABLE recurring_invoices DROP CONSTRAINT IF EXISTS ck_recurring_invoices_values;
ALTER TABLE recurring_invoices ADD CONSTRAINT ck_recurring_invoices_values
    CHECK (company_id > 0 AND day_of_month BETWEEN 1 AND 31 AND credit_days BETWEEN 0 AND 365
        AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0
        AND (last_invoice_id IS NULL) = (last_invoice_number IS NULL));

-- Terminada: la siguiente fecha pasa de la de fin.
ALTER TABLE recurring_invoices DROP CONSTRAINT IF EXISTS ck_recurring_invoices_status;
ALTER TABLE recurring_invoices ADD CONSTRAINT ck_recurring_invoices_status
    CHECK (status IN ('ACTIVE', 'PAUSED', 'FINISHED')
        AND (status = 'FINISHED') = (end_date IS NOT NULL AND next_date > end_date));

ALTER TABLE recurring_invoice_lines DROP CONSTRAINT IF EXISTS ck_recurring_invoice_lines_values;
ALTER TABLE recurring_invoice_lines ADD CONSTRAINT ck_recurring_invoice_lines_values
    CHECK (quantity > 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100
        AND (NOT itbis_exempt OR itbis_rate = 0));
