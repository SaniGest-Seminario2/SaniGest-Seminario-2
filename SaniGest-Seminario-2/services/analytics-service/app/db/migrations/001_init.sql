-- Hechos de ventas y compras (una fila por documento y por línea) y vistas de resumen por día.
-- Se guardan los hechos y no solo los totales: los resúmenes se recalculan con SQL y una proyección nueva se construye
-- sin volver a leer Kafka.

-- Deduplicación: un evento se aplica una sola vez (los productores son at-least-once).
CREATE TABLE processed_events (
    event_id     UUID PRIMARY KEY,
    event_type   TEXT        NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sales (
    sale_id           UUID PRIMARY KEY,
    company_id        BIGINT         NOT NULL,
    number            TEXT           NOT NULL,
    issue_date        DATE           NOT NULL,
    due_date          DATE,
    payment_condition TEXT           NOT NULL,
    receipt_type      TEXT           NOT NULL,
    customer_id       UUID           NOT NULL,
    created_by        UUID           NOT NULL,
    subtotal          NUMERIC(18, 2) NOT NULL,
    discount          NUMERIC(18, 2) NOT NULL,
    itbis             NUMERIC(18, 2) NOT NULL,
    total             NUMERIC(18, 2) NOT NULL,
    occurred_at       TIMESTAMPTZ    NOT NULL
);
CREATE INDEX ix_sales_company_date ON sales (company_id, issue_date);

CREATE TABLE sale_lines (
    sale_id      UUID           NOT NULL REFERENCES sales (sale_id) ON DELETE CASCADE,
    line_no      INT            NOT NULL,
    company_id   BIGINT         NOT NULL,
    issue_date   DATE           NOT NULL,
    product_id   UUID           NOT NULL,
    product_name TEXT           NOT NULL,
    item_type    TEXT           NOT NULL,
    quantity     NUMERIC(18, 4) NOT NULL,
    unit_price   NUMERIC(18, 4) NOT NULL,
    subtotal     NUMERIC(18, 2) NOT NULL,
    discount     NUMERIC(18, 2) NOT NULL,
    itbis        NUMERIC(18, 2) NOT NULL,
    total        NUMERIC(18, 2) NOT NULL,
    PRIMARY KEY (sale_id, line_no)
);
CREATE INDEX ix_sale_lines_company_product ON sale_lines (company_id, product_id, issue_date);

CREATE TABLE purchases (
    purchase_id       UUID PRIMARY KEY,
    company_id        BIGINT         NOT NULL,
    number            TEXT           NOT NULL,
    type              TEXT           NOT NULL,
    document_date     DATE           NOT NULL,
    due_date          DATE,
    payment_condition TEXT           NOT NULL,
    reception_status  TEXT,
    supplier_id       UUID           NOT NULL,
    expense_category  TEXT,
    asset_category    TEXT,
    created_by        UUID           NOT NULL,
    subtotal          NUMERIC(18, 2) NOT NULL,
    discount          NUMERIC(18, 2) NOT NULL,
    itbis             NUMERIC(18, 2) NOT NULL,
    total             NUMERIC(18, 2) NOT NULL,
    occurred_at       TIMESTAMPTZ    NOT NULL
);
CREATE INDEX ix_purchases_company_date ON purchases (company_id, document_date);

CREATE TABLE purchase_lines (
    purchase_id   UUID           NOT NULL REFERENCES purchases (purchase_id) ON DELETE CASCADE,
    line_no       INT            NOT NULL,
    company_id    BIGINT         NOT NULL,
    document_date DATE           NOT NULL,
    product_id    UUID,
    product_name  TEXT,
    description   TEXT,
    quantity      NUMERIC(18, 4) NOT NULL,
    unit_cost     NUMERIC(18, 4) NOT NULL,
    subtotal      NUMERIC(18, 2) NOT NULL,
    discount      NUMERIC(18, 2) NOT NULL,
    itbis         NUMERIC(18, 2) NOT NULL,
    total         NUMERIC(18, 2) NOT NULL,
    PRIMARY KEY (purchase_id, line_no)
);
CREATE INDEX ix_purchase_lines_company_product ON purchase_lines (company_id, product_id, document_date);

-- Resúmenes para el dashboard.
CREATE VIEW daily_sales AS
SELECT company_id,
       issue_date                                              AS day,
       count(*)                                                AS sale_count,
       sum(subtotal)                                           AS subtotal,
       sum(discount)                                           AS discount,
       sum(itbis)                                              AS itbis,
       sum(total)                                              AS total,
       sum(total) FILTER (WHERE payment_condition = 'CASH')    AS cash_total,
       sum(total) FILTER (WHERE payment_condition = 'CREDIT')  AS credit_total
FROM sales
GROUP BY company_id, issue_date;

CREATE VIEW daily_product_sales AS
SELECT company_id,
       issue_date        AS day,
       product_id,
       max(product_name) AS product_name,
       max(item_type)    AS item_type,
       sum(quantity)     AS quantity,
       sum(total)        AS total
FROM sale_lines
GROUP BY company_id, issue_date, product_id;

CREATE VIEW daily_purchases AS
SELECT company_id,
       document_date                                   AS day,
       type,
       count(*)                                        AS document_count,
       sum(subtotal)                                   AS subtotal,
       sum(itbis)                                      AS itbis,
       sum(total)                                      AS total
FROM purchases
GROUP BY company_id, document_date, type;
