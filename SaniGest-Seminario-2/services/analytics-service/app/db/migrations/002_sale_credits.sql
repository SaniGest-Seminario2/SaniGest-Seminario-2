-- Credit notes: what they subtract from each sale and from each of its lines. Sales are stored net; these tables
-- keep the detail and allow a note to arrive before its sale.
CREATE TABLE sale_credits (
    credit_note_id UUID PRIMARY KEY,
    sale_id        UUID           NOT NULL,
    company_id     BIGINT         NOT NULL,
    number         TEXT           NOT NULL,
    credit_date    DATE           NOT NULL,
    subtotal       NUMERIC(18, 2) NOT NULL,
    discount       NUMERIC(18, 2) NOT NULL,
    itbis          NUMERIC(18, 2) NOT NULL,
    total          NUMERIC(18, 2) NOT NULL,
    -- Whether it was already subtracted from the sale.
    applied        BOOLEAN        NOT NULL DEFAULT FALSE
);
CREATE INDEX ix_sale_credits_sale ON sale_credits (sale_id);

CREATE TABLE sale_credit_lines (
    credit_note_id UUID           NOT NULL REFERENCES sale_credits (credit_note_id) ON DELETE CASCADE,
    sale_line      INT            NOT NULL,
    quantity       NUMERIC(18, 4) NOT NULL,
    subtotal       NUMERIC(18, 2) NOT NULL,
    discount       NUMERIC(18, 2) NOT NULL,
    itbis          NUMERIC(18, 2) NOT NULL,
    total          NUMERIC(18, 2) NOT NULL,
    PRIMARY KEY (credit_note_id, sale_line)
);
