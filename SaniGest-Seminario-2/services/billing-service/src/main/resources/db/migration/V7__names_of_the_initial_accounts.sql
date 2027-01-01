-- The initial accounts were stored with their name in Spanish. Without a name of their own, each reader sees them in their
-- language by their code. The ones the company renamed keep what it wrote.
ALTER TABLE money_accounts ALTER COLUMN name DROP NOT NULL;
UPDATE money_accounts SET name = NULL WHERE (code, name) IN (
    ('GENERAL_CASH', 'Caja general'), ('PETTY_CASH', 'Caja chica'), ('CARDS_RECEIVABLE', 'Tarjetas por liquidar'));
ALTER TABLE money_accounts ADD CONSTRAINT ck_money_accounts_name
    CHECK (name IS NOT NULL OR (code IS NOT NULL AND code IN ('GENERAL_CASH', 'PETTY_CASH', 'CARDS_RECEIVABLE')));
