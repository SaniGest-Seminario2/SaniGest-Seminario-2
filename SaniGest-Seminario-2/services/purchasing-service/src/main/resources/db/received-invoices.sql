-- Facturas electronicas recibidas. Idempotente: se ejecuta en cada arranque, despues de la DDL de Hibernate.

-- El proveedor de facturacion puede entregar la misma factura mas de una vez.
CREATE UNIQUE INDEX IF NOT EXISTS uk_received_invoices_company_issuer_ncf
    ON received_invoices (company_id, issuer_tax_id, ncf);

CREATE INDEX IF NOT EXISTS ix_received_invoices_company_received ON received_invoices (company_id, received_at DESC);

-- Respuestas por enviar (ReceivedInvoiceResponder).
CREATE INDEX IF NOT EXISTS ix_received_invoices_due ON received_invoices (next_attempt_at)
    WHERE next_attempt_at IS NOT NULL;

-- Compra de una factura recibida: se busca por proveedor y e-NCF.
CREATE INDEX IF NOT EXISTS ix_purchases_company_supplier_ncf ON purchases (company_id, supplier_id, ncf)
    WHERE ncf IS NOT NULL;

ALTER TABLE received_invoices DROP CONSTRAINT IF EXISTS ck_received_invoices_values;
ALTER TABLE received_invoices ADD CONSTRAINT ck_received_invoices_values
    CHECK (company_id > 0 AND ncf ~ '^E31[0-9]{10}$' AND issuer_tax_id ~ '^([0-9]{9}|[0-9]{11})$');

ALTER TABLE received_invoices DROP CONSTRAINT IF EXISTS ck_received_invoices_response;
ALTER TABLE received_invoices ADD CONSTRAINT ck_received_invoices_response
    CHECK ((status = 'PENDING') = (responded_at IS NULL) AND (status = 'REJECTED') = (reason IS NOT NULL)
        AND (status <> 'PENDING' OR (response_sent_at IS NULL AND next_attempt_at IS NULL)));
