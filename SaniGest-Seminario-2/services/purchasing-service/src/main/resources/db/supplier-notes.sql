-- Notas de credito y debito de proveedores: restricciones que Hibernate no expresa. Idempotente (se ejecuta en cada
-- arranque, despues de la DDL de Hibernate y de db/purchases.sql). Spring separa por ';' (sin bloques DO): DROP + ADD.

-- Correlativo por empresa (SupplierNoteNumberSequence).
CREATE TABLE IF NOT EXISTS supplier_note_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_supplier_notes_company_number ON supplier_notes (company_id, number);

-- Registro idempotente: la misma clave en la empresa es la misma nota (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_supplier_notes_company_idempotency_key
    ON supplier_notes (company_id, idempotency_key);

-- Un proveedor no repite un NCF: la misma nota no se registra dos veces.
CREATE UNIQUE INDEX IF NOT EXISTS uk_supplier_notes_supplier_ncf ON supplier_notes (company_id, supplier_id, ncf);

CREATE INDEX IF NOT EXISTS ix_supplier_notes_purchase ON supplier_notes (company_id, purchase_id, number);

ALTER TABLE supplier_notes DROP CONSTRAINT IF EXISTS fk_supplier_notes_purchase;
ALTER TABLE supplier_notes ADD CONSTRAINT fk_supplier_notes_purchase
    FOREIGN KEY (purchase_id) REFERENCES purchases (id);

ALTER TABLE supplier_notes DROP CONSTRAINT IF EXISTS ck_supplier_notes_values;
ALTER TABLE supplier_notes ADD CONSTRAINT ck_supplier_notes_values
    CHECK (company_id > 0 AND goods_amount >= 0 AND services_amount >= 0 AND itbis >= 0
        AND coalesce(selective_tax, 0) >= 0 AND coalesce(other_taxes, 0) >= 0 AND coalesce(legal_tip, 0) >= 0
        AND goods_amount + services_amount > 0
        AND total = goods_amount + services_amount + itbis
            + coalesce(selective_tax, 0) + coalesce(other_taxes, 0) + coalesce(legal_tip, 0)
        AND settled BETWEEN 0 AND total
        AND ((kind = 'CREDIT' AND ncf ~ '^(B04[0-9]{8}|E34[0-9]{10})$')
            OR (kind = 'DEBIT' AND ncf ~ '^(B03[0-9]{8}|E33[0-9]{10})$')));

-- El dinero que se mueve lleva medio y cuenta; sin dinero, ninguno.
ALTER TABLE supplier_notes DROP CONSTRAINT IF EXISTS ck_supplier_notes_settlement;
ALTER TABLE supplier_notes ADD CONSTRAINT ck_supplier_notes_settlement
    CHECK ((settled > 0) = (payment_method IS NOT NULL) AND (settled > 0) = (payment_account_id IS NOT NULL)
        AND (payment_method IS NULL OR payment_method NOT IN ('TRANSFER', 'CHECK') OR payment_reference IS NOT NULL));

ALTER TABLE supplier_note_lines DROP CONSTRAINT IF EXISTS ck_supplier_note_lines_quantity;
ALTER TABLE supplier_note_lines ADD CONSTRAINT ck_supplier_note_lines_quantity CHECK (quantity > 0);
