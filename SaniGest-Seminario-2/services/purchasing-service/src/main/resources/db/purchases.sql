-- Purchases, expenses and assets: constraints Hibernate does not express. Idempotent (it runs on each startup, after
-- Hibernate's DDL). Spring runs the script split by ';' (no DO blocks): DROP + ADD keeps it idempotent.

-- Sequence per company (PurchaseNumberSequence).
CREATE TABLE IF NOT EXISTS purchase_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- Values of the PurchaseStatus enum. Hibernate creates purchases_status_check when creating the table, but with
-- ddl-auto=update it does not update it when values are added.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS purchases_status_check;
ALTER TABLE purchases ADD CONSTRAINT purchases_status_check CHECK (status IN ('DRAFT', 'REGISTERED', 'OPENING_BALANCE'));

-- The number is unique within each company: final guarantee of the sequence. An opening balance carries the number of the
-- supplier's invoice: it is only unique per supplier.
DROP INDEX IF EXISTS uk_purchases_company_number;
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_own_number ON purchases (company_id, number)
    WHERE status <> 'OPENING_BALANCE';
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_opening_supplier_number ON purchases (company_id, supplier_id, lower(number))
    WHERE status = 'OPENING_BALANCE';

-- Idempotent creation: the same key in the company is the same registered document (also with two simultaneous submissions).
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_idempotency_key
    ON purchases (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- List per company sorted by document date and number.
CREATE INDEX IF NOT EXISTS ix_purchases_company_document_date
    ON purchases (company_id, document_date DESC, number DESC);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_company_id_positive;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_company_id_positive CHECK (company_id > 0);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_amounts;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_amounts
    CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0
        AND COALESCE(debited, 0) >= 0 AND COALESCE(credited, 0) BETWEEN 0 AND total + COALESCE(debited, 0)
        AND balance <= total + COALESCE(debited, 0) - COALESCE(credited, 0));

-- Data of the 606. The earlier documents take the usual expense type and the default separation (the same rule as
-- CostType.defaultFor and Purchase): expenses are services; purchases and assets, goods.
UPDATE purchases SET cost_type = CASE
        WHEN type = 'PURCHASE' THEN 'COST_OF_SALES'
        WHEN type = 'ASSET' THEN 'ASSET_ACQUISITION'
        WHEN expense_category = 'RENT' THEN 'LEASES'
        ELSE 'WORK_SUPPLIES_SERVICES' END
    WHERE cost_type IS NULL;

UPDATE purchases SET services_amount = CASE WHEN type = 'EXPENSE' THEN subtotal - discount ELSE 0 END
    WHERE services_amount IS NULL;

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_dgii;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_dgii
    CHECK (cost_type IS NOT NULL AND services_amount IS NOT NULL
        AND services_amount >= 0 AND services_amount <= subtotal - discount
        AND (type <> 'PURCHASE' OR services_amount = 0));

-- What the 606 asks for besides the ITBIS invoiced (same rule as PurchasePolicy). Without a value it is zero.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_taxes;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_taxes
    CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0
        AND COALESCE(itbis_to_cost, 0) >= 0 AND COALESCE(itbis_proportional, 0) >= 0
        AND COALESCE(itbis_to_cost, 0) + COALESCE(itbis_proportional, 0) <= itbis);

-- Due date: required with CREDIT (not before the document); no due date with CASH (same rule as
-- PurchasePolicy).
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_due_date;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_due_date
    CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= document_date)
        OR (payment_condition = 'CASH' AND due_date IS NULL));

-- A draft has no payment status; a registered document always does. An opening balance is a payable.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_payment_status;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_payment_status
    CHECK ((status = 'DRAFT' AND payment_status IS NULL) OR (status = 'REGISTERED' AND payment_status IS NOT NULL)
        OR (status = 'OPENING_BALANCE' AND payment_status IS NOT NULL AND payment_condition = 'CREDIT'));

ALTER TABLE purchase_lines DROP CONSTRAINT IF EXISTS ck_purchase_lines_values;
ALTER TABLE purchase_lines ADD CONSTRAINT ck_purchase_lines_values
    CHECK (quantity > 0 AND unit_cost >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100);

-- Receipts of goods: a purchase can be received in several deliveries.
CREATE TABLE IF NOT EXISTS purchase_reception_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_receptions_company_number ON purchase_receptions (company_id, number);

CREATE UNIQUE INDEX IF NOT EXISTS uk_purchase_receptions_company_idempotency_key
    ON purchase_receptions (company_id, idempotency_key);

CREATE INDEX IF NOT EXISTS ix_purchase_receptions_purchase ON purchase_receptions (company_id, purchase_id, number);

ALTER TABLE purchase_receptions DROP CONSTRAINT IF EXISTS fk_purchase_receptions_purchase;
ALTER TABLE purchase_receptions ADD CONSTRAINT fk_purchase_receptions_purchase
    FOREIGN KEY (purchase_id) REFERENCES purchases (id);

ALTER TABLE purchase_reception_lines DROP CONSTRAINT IF EXISTS ck_purchase_reception_lines_quantity;
ALTER TABLE purchase_reception_lines ADD CONSTRAINT ck_purchase_reception_lines_quantity CHECK (quantity > 0);

-- Payment method and account only in the cash ones; in a registered document, both or neither (those from before they
-- were requested). The account belongs to Billing Service: without a foreign key.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_cash_payment;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_cash_payment
    CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
        AND (payment_condition = 'CASH'
            OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
        AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL)));
