-- Accounts payable and supplier payments: constraints Hibernate does not express. Idempotent (it runs on each startup,
-- after Hibernate's DDL and db/purchases.sql). Spring splits by ';' (no DO blocks): DROP + ADD.
-- Mirror of billing-service's db/receivables.sql.

-- Sequence of payment receipts per company (SupplierPaymentNumberSequence).
CREATE TABLE IF NOT EXISTS supplier_payment_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- The receipt number is unique within each company: final guarantee of the sequence.
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_payments_company_number ON purchase_payments (company_id, number);

-- Idempotent payment: the same key in the company is the same payment (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_payments_company_idempotency_key
    ON purchase_payments (company_id, idempotency_key);

-- History of a registered document and "Pagado en el periodo".
CREATE INDEX IF NOT EXISTS ix_purchase_payments_purchase ON purchase_payments (company_id, purchase_id, payment_date);
CREATE INDEX IF NOT EXISTS ix_purchase_payments_date ON purchase_payments (company_id, payment_date);

-- List of accounts payable: documents registered on credit and opening balances, by due date.
DROP INDEX IF EXISTS ix_purchases_company_payables;
CREATE INDEX IF NOT EXISTS ix_purchases_company_open_accounts
    ON purchases (company_id, due_date, number)
    WHERE status IN ('REGISTERED', 'OPENING_BALANCE') AND payment_condition = 'CREDIT';

ALTER TABLE purchase_payments DROP CONSTRAINT IF EXISTS fk_purchase_payments_purchase;
ALTER TABLE purchase_payments ADD CONSTRAINT fk_purchase_payments_purchase
    FOREIGN KEY (purchase_id) REFERENCES purchases (id);

ALTER TABLE purchase_payments DROP CONSTRAINT IF EXISTS ck_purchase_payments_values;
ALTER TABLE purchase_payments ADD CONSTRAINT ck_purchase_payments_values
    CHECK (company_id > 0 AND amount > 0 AND method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK')
        AND (method NOT IN ('TRANSFER', 'CHECK') OR reference IS NOT NULL));

-- Payment status consistent with the balance in the registered documents, counting their supplier notes.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_payment_status_balance;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_payment_status_balance
    CHECK (payment_status IS NULL
        OR (payment_status = 'PAID' AND balance = 0)
        OR (payment_status = 'PENDING' AND balance = total + COALESCE(debited, 0) - COALESCE(credited, 0))
        OR (payment_status = 'PARTIAL' AND balance > 0
            AND balance < total + COALESCE(debited, 0) - COALESCE(credited, 0)));
