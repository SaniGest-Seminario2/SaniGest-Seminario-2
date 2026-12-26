-- Una nota de crédito resta en su propia fecha en el estado de resultados (docs/report-api.md). La venta se guarda neta
-- y, devuelta entera, se borra: aquí queda lo necesario para reconstruir el mes de la factura.
ALTER TABLE sale_credits ADD COLUMN sale_date DATE;
ALTER TABLE sale_credit_lines ADD COLUMN product_id UUID, ADD COLUMN item_type TEXT;

-- Las notas ya aplicadas a una venta que aún existe. Las de una venta borrada quedan sin fecha y no cuentan en ningún mes.
UPDATE sale_credits c SET sale_date = s.issue_date FROM sales s WHERE s.sale_id = c.sale_id AND c.applied;
UPDATE sale_credit_lines cl SET product_id = l.product_id, item_type = l.item_type
FROM sale_credits c JOIN sale_lines l ON l.sale_id = c.sale_id
WHERE cl.credit_note_id = c.credit_note_id AND l.line_no = cl.sale_line AND c.applied;

CREATE INDEX ix_sale_credits_company ON sale_credits (company_id, credit_date);
