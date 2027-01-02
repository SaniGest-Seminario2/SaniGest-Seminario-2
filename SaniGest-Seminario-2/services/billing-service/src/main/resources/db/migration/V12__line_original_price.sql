-- Price the line would have had from the customer's price lists or the catalog, when somebody set another one by hand. NULL: nobody did,
-- or the line is from before it was stored. A credit note does not say it.
ALTER TABLE invoice_lines ADD COLUMN original_price NUMERIC(18, 2);
ALTER TABLE credit_note_lines ADD COLUMN original_price NUMERIC(18, 2);
ALTER TABLE quote_lines ADD COLUMN original_price NUMERIC(18, 2);
ALTER TABLE recurring_invoice_lines ADD COLUMN original_price NUMERIC(18, 2);
