-- Supplier credit and debit notes. The purchase is stored as in its invoice; each note adds or subtracts separately, so a
-- note can arrive before its purchase and subtract on its own date in the income statement (docs/report-api.md).
CREATE TABLE purchase_notes (
    note_id          UUID PRIMARY KEY,
    purchase_id      UUID           NOT NULL,
    company_id       BIGINT         NOT NULL,
    number           TEXT           NOT NULL,
    note_date        DATE           NOT NULL,
    -- Those of the document: the purchase does not need to have arrived.
    purchase_type    TEXT           NOT NULL,
    expense_category TEXT,
    -- Signed: negative in a credit note.
    net              NUMERIC(18, 2) NOT NULL,
    itbis            NUMERIC(18, 2) NOT NULL,
    total            NUMERIC(18, 2) NOT NULL
);
CREATE INDEX ix_purchase_notes_purchase ON purchase_notes (purchase_id);
CREATE INDEX ix_purchase_notes_company_date ON purchase_notes (company_id, note_date);

-- Purchases with their notes, on the purchase date: what the panels show, like sales with their credit notes.
CREATE VIEW net_purchases AS
SELECT p.company_id,
       p.document_date,
       p.type,
       p.subtotal - p.discount + n.net AS net,
       p.itbis + n.itbis               AS itbis,
       p.total + n.total               AS total
FROM purchases p
CROSS JOIN LATERAL (
    SELECT coalesce(sum(net), 0) AS net, coalesce(sum(itbis), 0) AS itbis, coalesce(sum(total), 0) AS total
    FROM purchase_notes WHERE purchase_id = p.purchase_id
) n;

DROP VIEW daily_purchases;
CREATE VIEW daily_purchases AS
SELECT company_id,
       document_date AS day,
       type,
       count(*)      AS document_count,
       sum(net)      AS net,
       sum(itbis)    AS itbis,
       sum(total)    AS total
FROM net_purchases
GROUP BY company_id, document_date, type;
