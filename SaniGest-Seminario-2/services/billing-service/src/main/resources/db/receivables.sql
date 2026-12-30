-- Accounts receivable and collections: constraints Hibernate does not express. Idempotent (it runs on each
-- startup, after Hibernate's DDL and db/invoices.sql). Spring splits by ';' (no DO blocks): DROP + ADD.

-- Sequence of receipts per company (PaymentNumberSequence).
CREATE TABLE IF NOT EXISTS payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- The receipt number is unique within each company: final guarantee of the sequence.
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoice_payments_company_number ON invoice_payments (company_id, number);

-- Idempotent collection: the same key in the company is the same collection (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_invoice_payments_company_idempotency_key
    ON invoice_payments (company_id, idempotency_key);

-- History of an invoice and "Cobrado en el periodo".
CREATE INDEX IF NOT EXISTS ix_invoice_payments_invoice ON invoice_payments (company_id, invoice_id, payment_date);
CREATE INDEX IF NOT EXISTS ix_invoice_payments_date ON invoice_payments (company_id, payment_date);

-- List of accounts receivable: issued on credit and opening balances, by due date.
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

-- What the customer withheld goes inside the amount. If it is all of it no money came in: neither payment method nor account.
ALTER TABLE invoice_payments ALTER COLUMN method DROP NOT NULL;
ALTER TABLE invoice_payments DROP CONSTRAINT IF EXISTS ck_invoice_payments_withheld;
ALTER TABLE invoice_payments ADD CONSTRAINT ck_invoice_payments_withheld
    CHECK (COALESCE(isr_withheld, 0) >= 0 AND COALESCE(itbis_withheld, 0) >= 0
        AND COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) <= amount
        AND (COALESCE(isr_withheld, 0) + COALESCE(itbis_withheld, 0) = amount) = (method IS NULL)
        AND (method IS NOT NULL OR account_id IS NULL));

-- Payment status consistent with the balance in the issued ones.
ALTER TABLE invoices DROP CONSTRAINT IF EXISTS ck_invoices_payment_status_balance;
ALTER TABLE invoices ADD CONSTRAINT ck_invoices_payment_status_balance
    CHECK (payment_status IS NULL
        OR (payment_status = 'PAID' AND balance = 0)
        OR (payment_status = 'PENDING' AND balance = total - COALESCE(credited, 0))
        OR (payment_status = 'PARTIAL' AND balance > 0 AND balance < total - COALESCE(credited, 0)));

-- The automatic ones have no user.
ALTER TABLE collection_reminders ALTER COLUMN sent_by DROP NOT NULL;

-- One payment reminder per receivable and day. They are deleted with an opening balance imported by mistake.
CREATE UNIQUE INDEX IF NOT EXISTS uk_collection_reminders_invoice_day
    ON collection_reminders (company_id, invoice_id, sent_on);

ALTER TABLE collection_reminders DROP CONSTRAINT IF EXISTS fk_collection_reminders_invoice;
ALTER TABLE collection_reminders ADD CONSTRAINT fk_collection_reminders_invoice
    FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE CASCADE;
