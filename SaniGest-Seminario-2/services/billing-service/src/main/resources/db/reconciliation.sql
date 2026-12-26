-- Conciliacion bancaria (docs/bank-reconciliation.md). Idempotente; despues de db/movements.sql.

-- Volver a importar el mismo estado de cuenta, o uno que se solapa, no duplica. occurrence distingue las lineas identicas.
CREATE UNIQUE INDEX IF NOT EXISTS uk_bank_statement_lines
    ON bank_statement_lines (account_id, line_date, amount, description, reference, occurrence);

ALTER TABLE bank_statement_lines DROP CONSTRAINT IF EXISTS fk_bank_statement_lines_account;
ALTER TABLE bank_statement_lines ADD CONSTRAINT fk_bank_statement_lines_account
    FOREIGN KEY (account_id) REFERENCES money_accounts (id);

ALTER TABLE bank_statement_lines DROP CONSTRAINT IF EXISTS ck_bank_statement_lines_values;
ALTER TABLE bank_statement_lines ADD CONSTRAINT ck_bank_statement_lines_values
    CHECK (company_id > 0 AND amount <> 0 AND occurrence > 0
        AND (reconciled_at IS NULL) = (reconciled_by_name IS NULL));

-- Un movimiento se concilia una sola vez en cada cuenta.
CREATE UNIQUE INDEX IF NOT EXISTS uk_reconciled_movements ON reconciled_movements (movement_id, account_id);
CREATE INDEX IF NOT EXISTS ix_reconciled_movements_line ON reconciled_movements (line_id);

ALTER TABLE reconciled_movements DROP CONSTRAINT IF EXISTS fk_reconciled_movements_line;
ALTER TABLE reconciled_movements ADD CONSTRAINT fk_reconciled_movements_line
    FOREIGN KEY (line_id) REFERENCES bank_statement_lines (id);
