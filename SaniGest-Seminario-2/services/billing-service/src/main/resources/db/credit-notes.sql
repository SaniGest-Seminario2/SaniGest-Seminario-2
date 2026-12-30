-- Credit notes: constraints Hibernate does not express. Idempotent (it runs on each startup, after Hibernate's DDL and
-- db/movements.sql). Spring splits by ';' (no DO blocks): DROP + ADD.

-- Sequence per company (CreditNoteNumberSequence).
CREATE TABLE IF NOT EXISTS credit_note_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_credit_notes_company_number ON credit_notes (company_id, number);
CREATE UNIQUE INDEX IF NOT EXISTS uk_credit_notes_company_ncf ON credit_notes (company_id, ncf);

-- Idempotent recording: the same key in the company is the same note (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_credit_notes_company_idempotency_key ON credit_notes (company_id, idempotency_key);

CREATE INDEX IF NOT EXISTS ix_credit_notes_invoice ON credit_notes (company_id, invoice_id, number);

ALTER TABLE credit_notes DROP CONSTRAINT IF EXISTS fk_credit_notes_invoice;
ALTER TABLE credit_notes ADD CONSTRAINT fk_credit_notes_invoice FOREIGN KEY (invoice_id) REFERENCES invoices (id);
ALTER TABLE credit_notes DROP CONSTRAINT IF EXISTS fk_credit_notes_refund_account;
ALTER TABLE credit_notes ADD CONSTRAINT fk_credit_notes_refund_account
    FOREIGN KEY (refund_account_id) REFERENCES money_accounts (id);

ALTER TABLE credit_notes DROP CONSTRAINT IF EXISTS ck_credit_notes_values;
ALTER TABLE credit_notes ADD CONSTRAINT ck_credit_notes_values
    CHECK (company_id > 0 AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total > 0
        AND refunded BETWEEN 0 AND total AND ncf ~ '^(B04[0-9]{8}|E34[0-9]{10})$');

-- Those of the invoice, in proportion to what was credited. Without a value it is zero.
ALTER TABLE credit_notes DROP CONSTRAINT IF EXISTS ck_credit_notes_taxes;
ALTER TABLE credit_notes ADD CONSTRAINT ck_credit_notes_taxes
    CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0);

-- A refund of money carries payment method and account; without a refund, neither.
ALTER TABLE credit_notes DROP CONSTRAINT IF EXISTS ck_credit_notes_refund;
ALTER TABLE credit_notes ADD CONSTRAINT ck_credit_notes_refund
    CHECK ((refunded > 0) = (refund_method IS NOT NULL) AND (refunded > 0) = (refund_account_id IS NOT NULL)
        AND (refund_method IS NULL OR refund_method NOT IN ('TRANSFER', 'CHECK') OR refund_reference IS NOT NULL));

ALTER TABLE credit_note_lines DROP CONSTRAINT IF EXISTS ck_credit_note_lines_values;
ALTER TABLE credit_note_lines ADD CONSTRAINT ck_credit_note_lines_values
    CHECK (invoice_line >= 0 AND quantity > 0 AND subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0);
