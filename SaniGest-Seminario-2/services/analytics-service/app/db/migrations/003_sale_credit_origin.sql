-- A credit note subtracts on its own date in the income statement (docs/report-api.md). The sale is stored net
-- and, when fully returned, deleted: what is needed to rebuild the invoice's month stays here.
ALTER TABLE sale_credits ADD COLUMN sale_date DATE;
ALTER TABLE sale_credit_lines ADD COLUMN product_id UUID, ADD COLUMN item_type TEXT;

-- The notes already applied to a sale that still exists. Those of a deleted sale have no date and count in no month.
UPDATE sale_credits c SET sale_date = s.issue_date FROM sales s WHERE s.sale_id = c.sale_id AND c.applied;
UPDATE sale_credit_lines cl SET product_id = l.product_id, item_type = l.item_type
FROM sale_credits c JOIN sale_lines l ON l.sale_id = c.sale_id
WHERE cl.credit_note_id = c.credit_note_id AND l.line_no = cl.sale_line AND c.applied;

CREATE INDEX ix_sale_credits_company ON sale_credits (company_id, credit_date);
