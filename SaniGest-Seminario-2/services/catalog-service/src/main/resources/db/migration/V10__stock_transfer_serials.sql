-- Serial numbers that a transfer takes, one for each unit, and those that have already arrived.
ALTER TABLE stock_transfer_lines
    ADD COLUMN serials          VARCHAR(60)[] NOT NULL DEFAULT '{}',
    ADD COLUMN received_serials VARCHAR(60)[] NOT NULL DEFAULT '{}';
