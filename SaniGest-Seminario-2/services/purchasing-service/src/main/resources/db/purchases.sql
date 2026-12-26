-- Compras, gastos y activos: restricciones que Hibernate no expresa. Idempotente (se ejecuta en cada arranque,
-- despues de la DDL de Hibernate). Spring ejecuta el script separado por ';' (sin bloques DO): DROP + ADD mantiene la
-- idempotencia.

-- Correlativo por empresa (PurchaseNumberSequence).
CREATE TABLE IF NOT EXISTS purchase_sequences (
    company_id BIGINT PRIMARY KEY,
    last_value BIGINT NOT NULL CHECK (last_value > 0)
);

-- Valores del enum PurchaseStatus. Hibernate crea purchases_status_check al crear la tabla, pero con ddl-auto=update no la
-- actualiza al anadir valores.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS purchases_status_check;
ALTER TABLE purchases ADD CONSTRAINT purchases_status_check CHECK (status IN ('DRAFT', 'REGISTERED', 'OPENING_BALANCE'));

-- El numero es unico dentro de cada empresa: garantia final del correlativo. Un saldo inicial lleva el numero de la factura
-- del proveedor: solo es unico por proveedor.
DROP INDEX IF EXISTS uk_purchases_company_number;
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_own_number ON purchases (company_id, number)
    WHERE status <> 'OPENING_BALANCE';
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_opening_supplier_number ON purchases (company_id, supplier_id, lower(number))
    WHERE status = 'OPENING_BALANCE';

-- Alta idempotente: la misma clave en la empresa es el mismo registro (tambien ante dos envios simultaneos).
CREATE UNIQUE INDEX IF NOT EXISTS uk_purchases_company_idempotency_key
    ON purchases (company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- Listado por empresa ordenado por fecha del documento y numero.
CREATE INDEX IF NOT EXISTS ix_purchases_company_document_date
    ON purchases (company_id, document_date DESC, number DESC);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_company_id_positive;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_company_id_positive CHECK (company_id > 0);

ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_amounts;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_amounts
    CHECK (subtotal >= 0 AND discount >= 0 AND itbis >= 0 AND total >= 0 AND balance >= 0
        AND COALESCE(debited, 0) >= 0 AND COALESCE(credited, 0) BETWEEN 0 AND total + COALESCE(debited, 0)
        AND balance <= total + COALESCE(debited, 0) - COALESCE(credited, 0));

-- Datos del 606. Los registros anteriores toman el tipo de gasto habitual y la separacion por defecto (la misma regla
-- que CostType.defaultFor y Purchase): los gastos son servicios; las compras y los activos, bienes.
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

-- Lo que pide el 606 ademas del ITBIS facturado (misma regla que PurchasePolicy). Sin valor es cero.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_taxes;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_taxes
    CHECK (COALESCE(selective_tax, 0) >= 0 AND COALESCE(other_taxes, 0) >= 0 AND COALESCE(legal_tip, 0) >= 0
        AND COALESCE(itbis_to_cost, 0) >= 0 AND COALESCE(itbis_proportional, 0) >= 0
        AND COALESCE(itbis_to_cost, 0) + COALESCE(itbis_proportional, 0) <= itbis);

-- Vencimiento: obligatorio con CREDIT (no anterior al documento); sin vencimiento con CASH (misma regla que
-- PurchasePolicy).
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_due_date;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_due_date
    CHECK ((payment_condition = 'CREDIT' AND due_date IS NOT NULL AND due_date >= document_date)
        OR (payment_condition = 'CASH' AND due_date IS NULL));

-- Un borrador no tiene estado de pago; un registro siempre. Un saldo inicial es una cuenta por pagar.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_payment_status;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_payment_status
    CHECK ((status = 'DRAFT' AND payment_status IS NULL) OR (status = 'REGISTERED' AND payment_status IS NOT NULL)
        OR (status = 'OPENING_BALANCE' AND payment_status IS NOT NULL AND payment_condition = 'CREDIT'));

ALTER TABLE purchase_lines DROP CONSTRAINT IF EXISTS ck_purchase_lines_values;
ALTER TABLE purchase_lines ADD CONSTRAINT ck_purchase_lines_values
    CHECK (quantity > 0 AND unit_cost >= 0 AND discount_percent BETWEEN 0 AND 100 AND itbis_rate BETWEEN 0 AND 100);

-- Recepciones de mercancia: una compra puede recibirse en varias entregas.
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

-- Medio y cuenta solo en los de contado; en un registro, ambos o ninguno (los anteriores a pedirlos). La cuenta es de
-- Billing Service: sin clave foranea.
ALTER TABLE purchases DROP CONSTRAINT IF EXISTS ck_purchases_cash_payment;
ALTER TABLE purchases ADD CONSTRAINT ck_purchases_cash_payment
    CHECK ((payment_method IS NULL OR payment_method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK'))
        AND (payment_condition = 'CASH'
            OR (payment_method IS NULL AND payment_account_id IS NULL AND payment_reference IS NULL))
        AND (status = 'DRAFT' OR (payment_method IS NULL) = (payment_account_id IS NULL)));
